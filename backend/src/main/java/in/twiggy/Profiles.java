package in.twiggy;

import static in.twiggy.Problem.require;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class Profiles {
    record Input(String city, String diet, List<String> allergens, Integer budget,
                 String address, Double lat, Double lng) {}
    record Profile(String city, String diet, Set<String> allergens, Integer budget, String address,
                   double lat, double lng, boolean estimated, UUID addressId, long version) {}

    private final JdbcTemplate db;
    private final Accounts accounts;
    private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder(12);
    private final String dummy = passwords.encode(UUID.randomUUID().toString());
    private static final SecureRandom random = new SecureRandom();
    private static final Set<String> diets = Set.of("veg","jain","eggetarian","nonveg");

    Profiles(JdbcTemplate db, Accounts accounts) {
        this.db = db;
        this.accounts = accounts;
    }

    static String secret() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static byte[] digest(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }

    String issue(UUID id) {
        String token = secret();
        db.update("insert into access_tokens(token_hash,user_id,expires_at) values (?,?,now()+interval '2 hours')",
                digest(token), id);
        return token;
    }

    UUID authenticate(String token) {
        if (token.length()!=43) return null;
        return db.queryForList("""
            select user_id from access_tokens where token_hash=? and revoked_at is null and expires_at>now()
            """, UUID.class,digest(token)).stream().findFirst().orElse(null);
    }

    UUID login(String email, String password) {
        var account = accounts.lookup(email.strip().toLowerCase(Locale.ROOT));
        if (password.getBytes(StandardCharsets.UTF_8).length > 72 ||
                !passwords.matches(password, account.map(a -> a.passwordHash).orElse(dummy)) || account.isEmpty())
            throw new Problem(401,"Incorrect email or password.");
        return account.get().id;
    }

    @Transactional
    public UUID create(String email, String password, Input data, boolean eval) {
        if (!eval) require(password.length()>=10 && password.getBytes(StandardCharsets.UTF_8).length<=72,
                "Use at least 10 characters and at most 72 bytes.");
        UUID id = db.queryForObject("""
            insert into users(email,password_hash,is_eval) values (?,?,?) returning id
            """,UUID.class,eval?null:email.strip().toLowerCase(Locale.ROOT),eval?null:passwords.encode(password),eval);
        save(id,data,eval);
        return id;
    }

    Map<String,Object> options() {
        return Map.of("cities",db.queryForList("select name from cities order by name",String.class),
                "allergens",db.queryForList("select code from allergens order by code",String.class),
                "diets",diets.stream().sorted().toList());
    }

    void lock(UUID user) {
        db.queryForObject("select user_id from user_profiles where user_id=? for update",UUID.class,user);
    }

    @Transactional
    public Profile update(UUID user, Input data) {
        lock(user);
        save(user,data,false);
        db.update("update carts set state='abandoned' where user_id=? and state='active'",user);
        db.update("update order_confirmations set invalidated_at=now() where user_id=? and invalidated_at is null",user);
        return get(user);
    }

    private void save(UUID id, Input p, boolean eval) {
        require(p!=null && p.city()!=null && p.diet()!=null && diets.contains(p.diet()),"Choose a supported diet and city.");
        require(p.budget()==null || p.budget()>0 && p.budget()<=1000000,"Budget must be positive.");
        var cities = db.queryForList("select * from cities where lower(name)=lower(?)",p.city().strip());
        require(!cities.isEmpty(),"Choose a supported city.");
        var city=cities.getFirst();
        require(p.allergens()!=null && p.allergens().size()<=20 &&
                db.queryForList("select code from allergens",String.class).containsAll(p.allergens()),
                "Choose supported allergens.");
        if (!eval) require(p.address()!=null && !p.address().isBlank() && p.address().length()<=250 &&
                p.lat()!=null && p.lng()!=null && Math.abs(p.lat())<=90 && Math.abs(p.lng())<=180,
                "Enter an address and valid delivery coordinates.");
        db.update("""
            insert into user_profiles(user_id,diet,budget_paise) values (?,?,?)
            on conflict(user_id) do update set diet=excluded.diet,budget_paise=excluded.budget_paise,
              version=user_profiles.version+1
            """,id,p.diet(),p.budget()==null?null:p.budget()*100L);
        db.update("delete from user_allergens where user_id=?",id);
        for (String code:new HashSet<>(p.allergens())) db.update("insert into user_allergens values (?,?)",id,code);
        db.update("""
            insert into addresses(user_id,city,address_line,lat,lng,is_city_estimate,is_default)
            values (?,?,?,?,?,?,true) on conflict(user_id) where is_default do update set
            city=excluded.city,address_line=excluded.address_line,lat=excluded.lat,lng=excluded.lng,
            is_city_estimate=excluded.is_city_estimate
            """,id,city.get("name"),eval?"City estimate":p.address().strip(),
                eval?city.get("eval_lat"):p.lat(),eval?city.get("eval_lng"):p.lng(),eval);
    }

    Profile get(UUID id) {
        return db.queryForObject("""
            select p.*,a.*,array(select allergen_code from user_allergens where user_id=p.user_id) as avoid
            from user_profiles p join addresses a using(user_id) where p.user_id=? and a.is_default
            """,(rs,i)->new Profile(rs.getString("city"),rs.getString("diet"),
                Set.of((String[])rs.getArray("avoid").getArray()),
                rs.getObject("budget_paise")==null?null:rs.getInt("budget_paise")/100,
                rs.getString("address_line"),rs.getDouble("lat"),rs.getDouble("lng"),
                rs.getBoolean("is_city_estimate"),rs.getObject("id",UUID.class),rs.getLong("version")),id);
    }
}
