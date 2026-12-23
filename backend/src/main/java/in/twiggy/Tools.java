package in.twiggy;

import java.util.*;
import static in.twiggy.Problem.require;

final class Tools {
    record Spec(String name,String description,List<String> required,List<String> fields,String output) {}
    static Spec spec(String name,String description,String required,String optional,String output) {
        return new Spec(name,description,words(required),words(required+" "+optional),output);
    }
    static List<String> words(String s) { return s.isBlank()?List.of():List.of(s.strip().split(" +")); }

    static final String FILTERS="query city cuisine veg jain_friendly diet min_rating max_price min_spice max_spice max_eta_minutes exclude_allergens limit";
    static final List<Spec> ALL=List.of(
        spec("search_restaurants","Find open venues and eligible dishes in your city. Prices in rupees.","",FILTERS+" restaurant_id","restaurants:array dishes:array count:integer estimated_location:boolean"),
        spec("get_menu","Show eligible dishes and opening status for a restaurant.","restaurant_id",FILTERS,"dishes:array restaurants:array count:integer estimated_location:boolean"),
        spec("add_to_cart","Add servings of one dish.","dish_id","quantity restaurant_id","cart"),
        spec("view_cart","Read the current cart.","","","cart"),
        spec("update_cart_item","Set an absolute serving count.","dish_id quantity","","cart"),
        spec("remove_from_cart","Remove a line.","dish_id","","cart"),
        spec("replace_cart_item","Replace a dish keeping quantity. Ask before switching restaurants.","dish_id replacement_id","allow_switch","cart"),
        spec("clear_cart","Clear all cart items.","","","cart"),
        spec("preview_order","Review cart, address and total. Ask for confirmation before checkout.","","","cart confirmation_id:string expires_at:string address:string extra_confirmation_required:boolean"),
        spec("place_order","Only after approval. For high totals ask again, then repeat with confirm_extra=true.","confirmation_id","confirm_extra","order_id:string status:string total:integer extra_confirmation_required:boolean message:string"),
        spec("track_order","Read simulated delivery status.","order_id","","order_id:string status:string total:integer items:array"),
        spec("cancel_order","Cancel before preparation begins.","order_id","","order_id:string status:string total:integer items:array"),
        spec("order_history","Read your recent orders.","","","orders:array")
    );

    static Map<String,Object> field(String key) {
        return switch(key) {
            case "quantity" -> range(1,99);
            case "limit" -> range(1,100);
            case "min_spice","max_spice" -> range(0,5);
            case "max_price","max_eta_minutes" -> range(1,1000000);
            case "min_rating" -> Map.of("type","number","minimum",0,"maximum",5);
            case "veg","jain_friendly","allow_switch","confirm_extra" -> Map.of("type","boolean");
            case "exclude_allergens" -> Map.of("type","array","items",Map.of("type","string"));
            case "diet" -> Map.of("type","string","enum",List.of("veg","jain","eggetarian","nonveg"));
            default -> Map.of("type","string","minLength",1,"maxLength",120);
        };
    }

    static Map<String,Object> range(int min,int max) {
        return Map.of("type","integer","minimum",min,"maximum",max);
    }

    static Map<String,Object> output(Spec spec) {
        Map<String,Object> props=new LinkedHashMap<>();
        for (var pair:words(spec.output().replace("cart","items:array total:integer version:integer eta_minutes:integer"))) {
            String[] kv=pair.split(":");
            props.put(kv[0],kv[1].equals("array")?Map.of("type","array","items",Map.of("type","object")):Map.of("type",kv[1]));
        }
        return Map.of("type","object","properties",props,"required",spec.name().equals("place_order")?List.of("total"):props.keySet());
    }

    static void validate(String name,Map<String,Object> args) {
        Spec spec=ALL.stream().filter(s->s.name().equals(name)).findFirst().orElseThrow(()->new Problem(404,"Unknown tool."));
        require(args.keySet().containsAll(spec.required()) && spec.fields().containsAll(args.keySet()),"Check tool arguments.");
        args.forEach((k,v)->{
            var schema=field(k);
            boolean valid=switch ((String)schema.get("type")) {
                case "integer","number" -> v instanceof Number n && n.doubleValue()>=(int)schema.get("minimum")
                        && n.doubleValue()<=(int)schema.get("maximum")
                        && (schema.get("type").equals("number") || n.doubleValue()==n.intValue());
                case "array" -> v instanceof List<?> list && list.size()<=20 && list.stream().allMatch(a->a instanceof String);
                case "boolean" -> v instanceof Boolean;
                default -> v instanceof String s && !s.isBlank() && s.length()<=120 &&
                        (!schema.containsKey("enum") || ((List<?>)schema.get("enum")).contains(s));
            };
            require(valid,"Invalid "+k+".");
        });
    }
}
