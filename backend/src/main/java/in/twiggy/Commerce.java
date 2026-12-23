package in.twiggy;

import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@Service
class Commerce {
    private final Profiles profiles;
    private final Catalogue catalogue;
    private final Carts carts;
    private final Orders orders;

    Commerce(Profiles profiles,Catalogue catalogue,Carts carts,Orders orders) {
        this.profiles=profiles;
        this.catalogue=catalogue;
        this.carts=carts;
        this.orders=orders;
    }

    @Transactional
    public Map<String,Object> call(UUID user,String tool,Map<String,Object> args) {
        Tools.validate(tool,args);
        profiles.lock(user);
        var profile=profiles.get(user);
        return switch(tool) {
            case "search_restaurants","get_menu" -> catalogue.search(profile,args,tool.equals("get_menu"));
            case "view_cart" -> carts.view(user,profile).result();
            case "preview_order" -> carts.preview(user,profile);
            case "place_order" -> orders.place(user,profile,(String)args.get("confirmation_id"),Boolean.TRUE.equals(args.get("confirm_extra")));
            case "track_order","cancel_order" -> {
                UUID id;
                try { id=UUID.fromString((String)args.get("order_id")); }
                catch (IllegalArgumentException e) { throw new Problem("Invalid order ID."); }
                yield orders.track(user,id,tool.equals("cancel_order"));
            }
            case "order_history" -> Map.of("orders",orders.history(user));
            default -> carts.edit(user,profile,tool,args);
        };
    }
}

@RestController
class CommerceApi {
    private final Commerce commerce;
    CommerceApi(Commerce commerce) { this.commerce=commerce; }

    @PostMapping("/api/tools/{name}")
    Object call(@RequestAttribute UUID user,@PathVariable String name,@RequestBody Map<String,Object> args) {
        return commerce.call(user,name,args);
    }
}
