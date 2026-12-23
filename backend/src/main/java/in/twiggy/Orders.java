package in.twiggy;

import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import static in.twiggy.Problem.require;

@Service
class Orders {
    private static final List<String> STEPS=List.of("PLACED","ACCEPTED","PREPARING","OUT_FOR_DELIVERY","DELIVERED");
    private static final int[] SECONDS={0,15,30,60,90};
    private final JdbcTemplate db;
    private final Carts carts;
    Orders(JdbcTemplate db,Carts carts) { this.db=db; this.carts=carts; }

    Map<String,Object> place(UUID user,Profiles.Profile p,String secret,boolean again) {
        var cart=carts.view(user,p);
        require(cart.id()!=null,"Preview the current cart first.");
        var previews=db.queryForList("""
            select id,confirmed_at from order_confirmations where secret_hash=? and user_id=? and cart_id=?
              and address_id=? and cart_version=? and profile_version=? and total_paise=? and eta_minutes=?
              and invalidated_at is null and expires_at>clock_timestamp() for update
            """,Profiles.digest(secret),user,cart.id(),p.addressId(),cart.version(),p.version(),
                cart.total()*100L,cart.eta_minutes());
        require(previews.size()==1,"Invalid or expired confirmation. Preview the cart again.");
        var preview=previews.getFirst();
        UUID id=(UUID)preview.get("id");
        boolean high=cart.total()>2000;
        if (preview.get("confirmed_at")==null) {
            require(!again,"Confirm the preview first.");
            db.update("update order_confirmations set confirmed_at=clock_timestamp() where id=?",id);
            if (high) return Map.of("extra_confirmation_required",true,"total",cart.total(),
                    "message","Above ₹2,000. Ask for a separate second approval before calling again with confirm_extra=true.");
        } else require(high && again,"A second explicit confirmation is required.");
        var order=db.queryForList("""
            insert into orders(user_id,cart_id,cart_version,restaurant_id,confirmation_id,total_paise,
              delivery_city,delivery_address,delivery_lat,delivery_lng,eta_minutes,confirmed_at,extra_confirmed_at)
            select user_id,cart_id,cart_version,?,id,total_paise,?,?,?,?,eta_minutes,confirmed_at,
              case when total_paise>200000 then clock_timestamp() end
            from order_confirmations where id=? and expires_at>clock_timestamp() returning id,placed_at
            """,cart.restaurant(),p.city(),p.address(),p.lat(),p.lng(),id);
        require(order.size()==1,"Preview expired.");
        UUID orderId=(UUID)order.getFirst().get("id");
        for (var line:cart.items()) db.update("insert into order_items values(?,?,?,?,?,?)",orderId,
                line.dish().id(),cart.restaurant(),line.dish().name(),line.quantity(),100L*line.dish().price());
        db.update("insert into order_status_history values(?,1,'PLACED',?)",orderId,order.getFirst().get("placed_at"));
        db.update("update carts set state='ordered' where id=?",cart.id());
        carts.invalidate(cart.id());
        return track(user,orderId,false);
    }

    // Reconcile elapsed time on reads as well as during the live event stream.
    Map<String,Object> track(UUID user,UUID id,boolean cancel) {
        var orders=db.queryForList("""
            select o.id as order_id,r.name as restaurant,o.total_paise/100 as total,o.placed_at,
              o.delivery_address,o.delivery_city,o.eta_minutes,clock_timestamp() as checked
            from orders o join restaurants r on r.id=o.restaurant_id where o.user_id=? and o.id=? for update of o
            """,user,id);
        if (orders.isEmpty()) throw new Problem(404,"Order not found.");
        var out=orders.getFirst();
        Instant start=((Timestamp)out.get("placed_at")).toInstant();
        long elapsed=Duration.between(start,((Timestamp)out.remove("checked")).toInstant()).getSeconds();
        String status=db.queryForObject("select status from order_status_history where order_id=? order by sequence_no desc limit 1",String.class,id);
        if (!"CANCELLED".equals(status)) {
            for (int i=STEPS.indexOf(status)+1;i<STEPS.size() && elapsed>=SECONDS[i];i++) {
                status=STEPS.get(i);
                db.update("insert into order_status_history values(?,?,?,?)",id,i+1,status,Timestamp.from(start.plusSeconds(SECONDS[i])));
            }
        }
        if (cancel) {
            require(Set.of("PLACED","ACCEPTED").contains(status),"Cancellation closes when preparation starts.");
            db.update("insert into order_status_history values(?,?,'CANCELLED',clock_timestamp())",id,STEPS.indexOf(status)+2);
            status="CANCELLED";
        }
        out.put("status",status);
        out.put("items",db.queryForList("""
            select dish_id,dish_name,quantity,unit_price_paise/100 as price from order_items where order_id=? order by dish_id
            """,id));
        return out;
    }

    List<Map<String,Object>> history(UUID user) {
        return db.queryForList("select id from orders where user_id=? order by placed_at desc limit 20",UUID.class,user)
                .stream().map(id->track(user,id,false)).toList();
    }
}
