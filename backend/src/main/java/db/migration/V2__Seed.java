package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.springframework.core.io.ClassPathResource;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;

public class V2__Seed extends BaseJavaMigration {
    @Override
    public void migrate(Context context) throws Exception {
        Connection db = context.getConnection();
        load(db, "restaurants", """
            create temporary table venues on commit drop as
            select * from jsonb_to_recordset(?::jsonb) as r(id text,name text,city text,cuisine text,
              description text,lat numeric,lng numeric,rating numeric,open_hours text,is_open boolean,price_band int)
            """);
        load(db, "dishes", """
            create temporary table menu on commit drop as
            select * from jsonb_to_recordset(?::jsonb) as d(id text,restaurant_id text,name text,
              veg_type text,jain_friendly boolean,spice_level int,allergens text[],price bigint,
              prep_minutes int,rating numeric)
            """);
        try (var sql = db.createStatement()) {
            sql.execute("insert into cities select city,avg(lat),avg(lng) from venues group by city");
            int restaurants = sql.executeUpdate("""
                insert into restaurants select id,name,city,cuisine,description,lat,lng,rating,
                  split_part(open_hours,'-',1)::time,split_part(open_hours,'-',2)::time,is_open,price_band
                  from venues
                """);
            int dishes = sql.executeUpdate("""
                insert into dishes select id,restaurant_id,name,veg_type,jain_friendly,
                  spice_level,price*100,prep_minutes,rating from menu
                """);
            sql.execute("insert into allergens select distinct unnest(allergens) from menu");
            int links = sql.executeUpdate("insert into dish_allergens select id,unnest(allergens) from menu");
            if (restaurants != 120 || dishes != 3000 || links != 3133)
                throw new SQLException("Unexpected challenge dataset counts");
        }
    }

    private void load(Connection db, String name, String query) throws Exception {
        var resource = new ClassPathResource("catalogue/" + name + ".json");
        if (!resource.exists()) throw new SQLException("Run python scripts/dataset.py before building");
        try (var statement = db.prepareStatement(query)) {
            statement.setString(1, resource.getContentAsString(StandardCharsets.UTF_8));
            statement.execute();
        }
    }
}
