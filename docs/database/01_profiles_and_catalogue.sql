-- PostgreSQL design draft. Run inside an empty schema.
CREATE DOMAIN latitude AS numeric(8,5) CHECK (VALUE BETWEEN -90 AND 90);
CREATE DOMAIN longitude AS numeric(8,5) CHECK (VALUE BETWEEN -180 AND 180);
CREATE DOMAIN rating AS numeric(2,1) CHECK (VALUE BETWEEN 0 AND 5);

CREATE TABLE cities (
    name text PRIMARY KEY CHECK (btrim(name) <> ''),
    eval_lat latitude NOT NULL,
    eval_lng longitude NOT NULL
);

CREATE TABLE users (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    is_eval boolean NOT NULL DEFAULT false,
    email text,
    password_hash text,
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK (CASE WHEN is_eval THEN email IS NULL AND password_hash IS NULL
                ELSE email IS NOT NULL AND btrim(email) <> ''
                 AND password_hash IS NOT NULL AND password_hash <> '' END)
);
CREATE UNIQUE INDEX users_email ON users (lower(btrim(email)));

CREATE TABLE user_profiles (
    user_id uuid PRIMARY KEY REFERENCES users ON DELETE CASCADE,
    diet text NOT NULL CHECK (diet IN ('veg', 'jain', 'eggetarian', 'nonveg')),
    budget_paise bigint CHECK (budget_paise > 0),
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0)
);

CREATE TABLE addresses (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid NOT NULL REFERENCES user_profiles ON DELETE CASCADE,
    city text NOT NULL REFERENCES cities,
    address_line text,
    lat latitude NOT NULL,
    lng longitude NOT NULL,
    is_city_estimate boolean NOT NULL DEFAULT false,
    is_default boolean NOT NULL DEFAULT false,
    CHECK (is_city_estimate OR (address_line IS NOT NULL AND btrim(address_line) <> '')),
    UNIQUE (user_id, id)
);
CREATE UNIQUE INDEX one_default_address ON addresses (user_id) WHERE is_default;

CREATE TABLE access_tokens (
    token_hash bytea PRIMARY KEY CHECK (octet_length(token_hash) = 32),
    user_id uuid NOT NULL REFERENCES users ON DELETE CASCADE,
    issued_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    revoked_at timestamptz,
    CHECK (expires_at > issued_at)
);
CREATE INDEX tokens_by_user ON access_tokens (user_id);

CREATE TABLE allergens (
    code text PRIMARY KEY CHECK (code ~ '^[a-z]+(_[a-z]+)*$')
);

CREATE TABLE user_allergens (
    user_id uuid REFERENCES user_profiles ON DELETE CASCADE,
    allergen_code text REFERENCES allergens,
    PRIMARY KEY (user_id, allergen_code)
);

CREATE TABLE restaurants (
    id text PRIMARY KEY CHECK (id ~ '^R[0-9]{3}$'),
    name text NOT NULL CHECK (btrim(name) <> ''),
    city text NOT NULL REFERENCES cities,
    cuisine text NOT NULL,
    description text NOT NULL,
    lat latitude NOT NULL,
    lng longitude NOT NULL,
    rating rating NOT NULL,
    opens_at time NOT NULL,
    closes_at time NOT NULL,
    is_open boolean NOT NULL,
    price_band smallint NOT NULL CHECK (price_band BETWEEN 1 AND 4)
);
CREATE INDEX open_restaurants ON restaurants (city, cuisine, rating DESC) WHERE is_open;

CREATE TABLE dishes (
    id text PRIMARY KEY CHECK (id ~ '^D[0-9]{4}$'),
    restaurant_id text NOT NULL REFERENCES restaurants,
    name text NOT NULL CHECK (btrim(name) <> ''),
    veg_type text NOT NULL CHECK (veg_type IN ('veg', 'egg', 'nonveg')),
    jain_friendly boolean NOT NULL CHECK (NOT jain_friendly OR veg_type = 'veg'),
    spice_level smallint NOT NULL CHECK (spice_level BETWEEN 0 AND 5),
    price_paise bigint NOT NULL CHECK (price_paise > 0),
    prep_minutes smallint NOT NULL CHECK (prep_minutes > 0),
    rating rating NOT NULL,
    UNIQUE (restaurant_id, id)
);

CREATE TABLE dish_allergens (
    dish_id text REFERENCES dishes ON DELETE CASCADE,
    allergen_code text REFERENCES allergens,
    PRIMARY KEY (dish_id, allergen_code)
);
CREATE INDEX dishes_by_allergen ON dish_allergens (allergen_code, dish_id);
