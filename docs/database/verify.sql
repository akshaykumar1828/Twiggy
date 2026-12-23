-- psql -X -f /path/to/verify.sql from the supplied v1 CSV directory.
-- Run against a disposable PostgreSQL database. No persistent changes.
\set ON_ERROR_STOP on
BEGIN;
CREATE SCHEMA twiggy_design_test;
SET LOCAL search_path = twiggy_design_test, pg_catalog;
\ir 01_profiles_and_catalogue.sql
\ir 02_checkout_and_chat.sql

CREATE TEMP TABLE raw_r (id text, name text, city text, cuisine text, description text,
    lat numeric, lng numeric, rating numeric, hours text, is_open boolean, price_band smallint);
CREATE TEMP TABLE raw_d (id text, restaurant_id text, name text, veg_type text, jain boolean,
    spice smallint, allergens text, price bigint, prep smallint, rating numeric);
\copy raw_r FROM 'restaurants.csv' CSV HEADER
\copy raw_d FROM 'dishes.csv' CSV HEADER
INSERT INTO cities SELECT city, avg(lat), avg(lng) FROM raw_r GROUP BY city;
INSERT INTO restaurants SELECT id, name, city, cuisine, description, lat, lng, rating,
    split_part(hours, '-', 1)::time, split_part(hours, '-', 2)::time, is_open, price_band FROM raw_r;
INSERT INTO dishes SELECT id, restaurant_id, name, veg_type, jain, spice, price * 100, prep, rating FROM raw_d;
INSERT INTO allergens SELECT DISTINCT unnest(string_to_array(allergens, ';')) FROM raw_d;
INSERT INTO dish_allergens SELECT id, unnest(string_to_array(allergens, ';')) FROM raw_d;
SELECT count(*) AS dishes, count(*) FILTER (WHERE spice_level = 0) AS zero_spice FROM dishes;

DO $test$
DECLARE
    buyer uuid;
    other_user uuid;
    location uuid;
    basket uuid;
    preview uuid;
    purchase uuid;
    approved timestamptz := now();
BEGIN
    IF (SELECT count(*) FROM restaurants) <> 120
        OR (SELECT count(*) FROM cities) <> 6
        OR (SELECT count(*) FROM dishes) <> 3000
        OR (SELECT count(*) FROM dishes WHERE spice_level = 0) <> 430
        OR (SELECT count(*) FROM dish_allergens) <> 3133 THEN
        RAISE EXCEPTION 'Unexpected v1 dataset counts';
    END IF;

    INSERT INTO users (is_eval) VALUES (true) RETURNING id INTO buyer;
    INSERT INTO users (is_eval) VALUES (true) RETURNING id INTO other_user;
    INSERT INTO user_profiles (user_id, diet) VALUES (buyer, 'veg'), (other_user, 'jain');
    INSERT INTO addresses (user_id, city, lat, lng, is_city_estimate, is_default)
        SELECT buyer, name, eval_lat, eval_lng, true, true FROM cities WHERE name = 'Bengaluru'
        RETURNING id INTO location;
    INSERT INTO carts (user_id, restaurant_id) VALUES (buyer, 'R001') RETURNING id INTO basket;

    BEGIN
        INSERT INTO carts (user_id, restaurant_id) VALUES (buyer, 'R002');
        RAISE EXCEPTION 'Duplicate active cart allowed';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO conversation_sessions (user_id, cart_id) VALUES (other_user, basket);
        RAISE EXCEPTION 'Cross-user cart attached to conversation';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO cart_items VALUES (basket, 'D0026', 'R001', 1);
        RAISE EXCEPTION 'Dish from another restaurant allowed';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO cart_items VALUES (basket, 'D0001', 'R001', 0);
        RAISE EXCEPTION 'Zero quantity allowed';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    INSERT INTO cart_items VALUES (basket, 'D0001', 'R001', 6);

    -- Six D0001 at 343 rupees each. Use only synthetic secrets in this test.
    INSERT INTO order_confirmations (secret_hash, user_id, cart_id, address_id,
        cart_version, profile_version, total_paise, eta_minutes, issued_at, expires_at)
    VALUES (sha256('test'::bytea), buyer, basket, location,
        0, 0, 205800, 28, approved - interval '1 minute', approved + interval '4 minutes')
    RETURNING id INTO preview;
    BEGIN
        UPDATE order_confirmations SET confirmed_at = expires_at WHERE id = preview;
        RAISE EXCEPTION 'Expired first confirmation allowed';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    UPDATE order_confirmations SET confirmed_at = approved WHERE id = preview;

    BEGIN
        INSERT INTO orders (user_id, cart_id, cart_version, restaurant_id, confirmation_id,
            total_paise, delivery_city, delivery_address, delivery_lat, delivery_lng, eta_minutes, confirmed_at)
        SELECT buyer, basket, 0, 'R001', preview, 205800, city, 'City estimate', lat, lng, 28, approved
            FROM addresses WHERE id = location;
        RAISE EXCEPTION 'Missing high-value approval allowed';
    EXCEPTION WHEN check_violation THEN NULL;
    END;

    INSERT INTO orders (user_id, cart_id, cart_version, restaurant_id, confirmation_id,
        total_paise, delivery_city, delivery_address, delivery_lat, delivery_lng, eta_minutes,
        confirmed_at, extra_confirmed_at)
    SELECT buyer, basket, 0, 'R001', preview, 205800, city, 'City estimate', lat, lng, 28,
        approved, clock_timestamp() FROM addresses WHERE id = location
    RETURNING id INTO purchase;
    BEGIN
        UPDATE orders SET user_id = other_user WHERE id = purchase;
        RAISE EXCEPTION 'Cross-user order allowed';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;
    BEGIN
        UPDATE orders SET total_paise = 200000 WHERE id = purchase;
        RAISE EXCEPTION 'Total differs from preview';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;
    BEGIN
        UPDATE orders SET cart_version = 1 WHERE id = purchase;
        RAISE EXCEPTION 'Mismatched version allowed';
    EXCEPTION WHEN foreign_key_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO orders (user_id, cart_id, cart_version, restaurant_id, confirmation_id,
            total_paise, delivery_city, delivery_address, delivery_lat, delivery_lng, eta_minutes,
            confirmed_at, extra_confirmed_at)
        SELECT user_id, cart_id, cart_version, restaurant_id, confirmation_id, total_paise,
            delivery_city, delivery_address, delivery_lat, delivery_lng, eta_minutes,
            confirmed_at, extra_confirmed_at FROM orders WHERE id = purchase;
        RAISE EXCEPTION 'Duplicate checkout allowed';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    INSERT INTO order_items SELECT purchase, id, restaurant_id, name, 6, price_paise
        FROM dishes WHERE id = 'D0001';
    INSERT INTO order_status_history VALUES (purchase, 1, 'PLACED', clock_timestamp());
    UPDATE carts SET state = 'ordered' WHERE id = basket;
    RAISE NOTICE 'v1 catalogue, checkout and 10 rejection cases passed';
END
$test$;
ROLLBACK;
