package in.twiggy;

import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import static in.twiggy.Problem.require;
import static in.twiggy.Catalogue.*;

@Service
class Carts {
    record Line(Dish dish,int quantity) {
        int subtotal() { return dish.price()*quantity; }
    }
    record Cart(UUID id,long version,List<Line> items,int total,int eta_minutes) {
        String restaurant() { return items.getFirst().dish().restaurant_id(); }
        Map<String,Object> result() {
            return Map.of("items",items,"total",total,"eta_minutes",eta_minutes,"version",version);
        }
    }
    private final JdbcTemplate db;
    private final Catalogue catalogue;
    Carts(JdbcTemplate db,Catalogue catalogue) { this.db=db; this.catalogue=catalogue; }

    Cart view(UUID user,Profiles.Profile p) {
        var records=db.queryForList("select id,version from carts where user_id=? and state='active' for update",user);
        if (records.isEmpty()) return new Cart(null,0,List.of(),0,0);
        UUID id=(UUID)records.getFirst().get("id");
        var items=new ArrayList<Line>();
        for(var item:db.queryForList("select dish_id,quantity from cart_items where cart_id=? order by dish_id",id)) {
            items.add(new Line(catalogue.eligible(p,(String)item.get("dish_id")),(Integer)item.get("quantity")));
        }
        int sum=items.stream().mapToInt(Line::subtotal).sum();
        require(p.budget()==null || sum<=p.budget(),"This exceeds your budget. Change your selection or profile budget.");
        return new Cart(id,(Long)records.getFirst().get("version"),items,sum,
                items.stream().mapToInt(l->l.dish().eta_minutes()).max().orElse(0));
    }

    Map<String,Object> edit(UUID user,Profiles.Profile p,String tool,Map<String,Object> args) {
        var row=db.queryForList("select id,restaurant_id from carts where user_id=? and state='active' for update",user);
        UUID cart=row.isEmpty()?null:(UUID)row.getFirst().get("id");
        String id=(String)args.get("dish_id");
        int quantity=number(args,"quantity",1);
        if (tool.equals("add_to_cart")) {
            Dish dish=catalogue.eligible(p,id);
            require(!args.containsKey("restaurant_id") || dish.restaurant_id().equals(args.get("restaurant_id")),
                    "Dish does not belong to this restaurant.");
            if (cart==null) cart=db.queryForObject("insert into carts(user_id,restaurant_id) values (?,?) returning id",
                    UUID.class,user,dish.restaurant_id());
            else require(row.getFirst().get("restaurant_id").equals(dish.restaurant_id()),
                    "Your cart contains items from another restaurant. Clear it before switching.");
            int changed=db.update("""
                insert into cart_items(cart_id,dish_id,restaurant_id,quantity) values(?,?,?,?)
                on conflict(cart_id,dish_id) do update set quantity=cart_items.quantity+excluded.quantity
                where cart_items.quantity+excluded.quantity<=99
                """,cart,id,dish.restaurant_id(),quantity);
            require(changed==1,"Limit each dish to 99 servings.");
        } else {
            require(cart!=null,"Your cart is empty.");
            int changed=switch (tool) {
                case "clear_cart" -> db.update("delete from cart_items where cart_id=?",cart);
                case "remove_from_cart" -> db.update("delete from cart_items where cart_id=? and dish_id=?",cart,id);
                case "update_cart_item" -> db.update("update cart_items set quantity=? where cart_id=? and dish_id=?",quantity,cart,id);
                case "replace_cart_item" -> {
                    Dish next=catalogue.eligible(p,(String)args.get("replacement_id"));
                    boolean switching=!next.restaurant_id().equals(row.getFirst().get("restaurant_id"));
                    if (switching) {
                        require(db.queryForObject("select count(*) from cart_items where cart_id=?",Integer.class,cart)==1,
                                "Only a single-item cart can switch restaurants.");
                        require(Boolean.TRUE.equals(args.get("allow_switch")),"Confirm the restaurant change first.");
                        require(db.update("update carts set state='abandoned' where id=? and exists (select 1 from cart_items where cart_id=? and dish_id=?)",
                                cart,cart,id)==1,"Select an item in the cart.");
                        yield db.update("""
                            with new_cart as (insert into carts(user_id,restaurant_id) values(?,?) returning id)
                            insert into cart_items select n.id,?, ?,i.quantity from new_cart n,cart_items i
                            where i.cart_id=? and i.dish_id=?
                            """,user,next.restaurant_id(),next.id(),next.restaurant_id(),cart,id);
                    }
                    require(!db.queryForObject("select exists(select 1 from cart_items where cart_id=? and dish_id=?)",
                            Boolean.class,cart,next.id()),"That dish is already in the cart. Edit its quantity instead.");
                    yield db.update("update cart_items set dish_id=? where cart_id=? and dish_id=?",next.id(),cart,id);
                }
                default -> throw new Problem("Unknown cart operation.");
            };
            require(changed==1 || tool.equals("clear_cart"),"That item is not in your cart.");
        }
        db.update("""
            update carts set version=version+1, state=case when exists
            (select 1 from cart_items where cart_id=?) then 'active' else 'abandoned' end
            where id=? and state='active'
            """,cart,cart);
        invalidate(cart);
        return view(user,p).result();
    }

    void invalidate(UUID cart) {
        db.update("update order_confirmations set invalidated_at=clock_timestamp() where cart_id=? and invalidated_at is null",cart);
    }

    Map<String,Object> preview(UUID user,Profiles.Profile p) {
        var cart=view(user,p);
        require(!cart.items().isEmpty(),"Your cart is empty.");
        invalidate(cart.id());
        String secret=Profiles.secret();
        Instant expiry=db.queryForObject("""
            insert into order_confirmations(secret_hash,user_id,cart_id,address_id,cart_version,
              profile_version,total_paise,eta_minutes,expires_at)
            values (?,?,?,?,?,?,?,?,clock_timestamp()+interval '5 minutes') returning expires_at
            """,(rs,i)->rs.getTimestamp(1).toInstant(),Profiles.digest(secret),user,cart.id(),p.addressId(),
                cart.version(),p.version(),100L*cart.total(),cart.eta_minutes());
        var result=new LinkedHashMap<>(cart.result());
        result.put("confirmation_id",secret);
        result.put("expires_at",expiry.toString());
        result.put("extra_confirmation_required",cart.total()>2000);
        result.put("address",p.address()+", "+p.city());
        return result;
    }
}
