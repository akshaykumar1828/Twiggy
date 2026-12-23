package in.twiggy;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import static in.twiggy.Problem.require;

@Service
class Catalogue {
    record Dish(String id, String name, String restaurant_id, String restaurant, String city, String cuisine,
                boolean is_open, double restaurant_rating, double rating, String veg_type, boolean jain_friendly,
                List<String> allergens, int price, int spice_level, int prep_minutes, int eta_minutes) {
        boolean fits(String diet) {
            return switch (diet) {
                case "nonveg" -> true;
                case "eggetarian" -> !veg_type.equals("nonveg");
                case "jain" -> jain_friendly && veg_type.equals("veg");
                case "veg" -> veg_type.equals("veg");
                default -> false;
            };
        }

        boolean safe(Profiles.Profile profile) {
            return fits(profile.diet()) && Collections.disjoint(allergens,profile.allergens());
        }

        boolean matches(Map<String,Object> f) {
            String text=(name+" "+cuisine+" "+restaurant).toLowerCase(Locale.ROOT);
            return text.contains(string(f,"query")) && cuisine.toLowerCase(Locale.ROOT).contains(string(f,"cuisine"))
                    && (!f.containsKey("diet") || fits(string(f,"diet")))
                    && (!Boolean.TRUE.equals(f.get("veg")) || fits("veg"))
                    && (!Boolean.TRUE.equals(f.get("jain_friendly")) || jain_friendly)
                    && Collections.disjoint(allergens,(List<?>)f.getOrDefault("exclude_allergens",List.of()))
                    && price<=number(f,"max_price",Integer.MAX_VALUE)
                    && restaurant_rating>=((Number)f.getOrDefault("min_rating",0)).doubleValue()
                    && eta_minutes<=number(f,"max_eta_minutes",Integer.MAX_VALUE)
                    && spice_level>=number(f,"min_spice",0) && spice_level<=number(f,"max_spice",5);
        }
    }

    private final JdbcTemplate db;
    Catalogue(JdbcTemplate db) { this.db=db; }

    static String string(Map<String,Object> f,String key) {
        return ((String)f.getOrDefault(key,"")).toLowerCase(Locale.ROOT).strip();
    }
    static int number(Map<String,Object> f,String key,int fallback) {
        return ((Number)f.getOrDefault(key,fallback)).intValue();
    }

    // Great-circle distance at an assumed urban travel speed of 24 km/h.
    static int travel(double fromLat,double fromLng,double toLat,double toLng) {
        double a=Math.pow(Math.sin(Math.toRadians(toLat-fromLat)/2),2)
                +Math.cos(Math.toRadians(fromLat))*Math.cos(Math.toRadians(toLat))
                *Math.pow(Math.sin(Math.toRadians(toLng-fromLng)/2),2);
        return (int)Math.ceil(2*6371*Math.asin(Math.sqrt(Math.min(1,a)))*60/24);
    }

    List<Dish> read(Profiles.Profile p,String restaurant,String dish) {
        return db.query("""
            select d.*,r.name as venue,r.city,r.cuisine,r.lat,r.lng,r.rating as stars,r.is_open,
            array(select allergen_code from dish_allergens where dish_id=d.id order by allergen_code) as avoid
            from dishes d join restaurants r on d.restaurant_id=r.id
            where r.city=? and (?='' or r.id=?) and (?='' or d.id=?)
            order by d.rating desc,d.price_paise,d.id
            """,(rs,i)->new Dish(rs.getString("id"),rs.getString("name"),rs.getString("restaurant_id"),
                rs.getString("venue"),rs.getString("city"),rs.getString("cuisine"),rs.getBoolean("is_open"),
                rs.getDouble("stars"),rs.getDouble("rating"),rs.getString("veg_type"),rs.getBoolean("jain_friendly"),
                List.of((String[])rs.getArray("avoid").getArray()),rs.getInt("price_paise")/100,
                rs.getInt("spice_level"),rs.getInt("prep_minutes"),
                rs.getInt("prep_minutes")+travel(p.lat(),p.lng(),rs.getDouble("lat"),rs.getDouble("lng"))),
                p.city(),restaurant,restaurant,dish,dish);
    }

    Dish eligible(Profiles.Profile p,String id) {
        var d=read(p,"",id).stream().findFirst().orElseThrow(()->new Problem(404,"Dish unavailable in this city."));
        require(d.is_open(),"This restaurant is closed.");
        require(d.safe(p),"This dish conflicts with your diet or declared allergies.");
        return d;
    }

    Map<String,Object> search(Profiles.Profile p,Map<String,Object> args,boolean menu) {
        String venue=(String)args.getOrDefault("restaurant_id","");
        require(!args.containsKey("city") || p.city().equalsIgnoreCase(string(args,"city")),"Select your delivery city first.");
        if (args.containsKey("exclude_allergens")) {
            var supported=db.queryForList("select code from allergens",String.class);
            require(supported.containsAll((List<?>)args.get("exclude_allergens")),"Unknown allergen. Check the supported list.");
        }
        List<Dish> all=read(p,venue,"");
        if (menu && all.isEmpty()) throw new Problem(404,"Restaurant unavailable in this city.");
        var dishes=all.stream().filter(d -> (menu || d.is_open()) && d.safe(p) && d.matches(args))
                .filter(d -> p.budget()==null || d.price()<=p.budget()).toList();
        Map<String,Object> venues=new LinkedHashMap<>();
        for (var d:dishes) venues.putIfAbsent(d.restaurant_id(),Map.of(
                "id",d.restaurant_id(),"name",d.restaurant(),"city",d.city(),"cuisine",d.cuisine(),
                "rating",d.restaurant_rating(),"is_open",d.is_open(),"match",d));
        return Map.of("restaurants",venues.values(),"dishes",dishes.stream().limit(number(args,"limit",30)).toList(),
                "count",dishes.size(),"estimated_location",p.estimated());
    }
}
