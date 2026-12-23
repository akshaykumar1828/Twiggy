-- A cart is opened with its first item. Keep checked-out carts for audit.
CREATE TABLE carts (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid NOT NULL REFERENCES user_profiles,
    restaurant_id text NOT NULL REFERENCES restaurants,
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    state text NOT NULL DEFAULT 'active' CHECK (state IN ('active', 'abandoned', 'ordered')),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (id, user_id),
    UNIQUE (id, restaurant_id, version),
    UNIQUE (id, restaurant_id)
);
CREATE UNIQUE INDEX one_active_cart ON carts (user_id) WHERE state = 'active';

CREATE TABLE cart_items (
    cart_id uuid,
    dish_id text,
    restaurant_id text NOT NULL,
    quantity integer NOT NULL CHECK (quantity > 0),
    PRIMARY KEY (cart_id, dish_id),
    FOREIGN KEY (cart_id, restaurant_id) REFERENCES carts (id, restaurant_id) ON DELETE CASCADE,
    FOREIGN KEY (restaurant_id, dish_id) REFERENCES dishes (restaurant_id, id)
);

-- The external confirmation secret is returned once. Its digest is separate
-- from the internal id used by foreign keys.
CREATE TABLE order_confirmations (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    secret_hash bytea UNIQUE NOT NULL CHECK (octet_length(secret_hash) = 32),
    user_id uuid NOT NULL,
    cart_id uuid NOT NULL,
    address_id uuid NOT NULL,
    cart_version bigint NOT NULL CHECK (cart_version >= 0),
    profile_version bigint NOT NULL CHECK (profile_version >= 0),
    total_paise bigint NOT NULL CHECK (total_paise > 0),
    eta_minutes integer NOT NULL CHECK (eta_minutes > 0),
    issued_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    invalidated_at timestamptz,
    confirmed_at timestamptz,
    CHECK (confirmed_at >= issued_at AND confirmed_at < expires_at),
    CHECK (expires_at > issued_at),
    FOREIGN KEY (cart_id, user_id) REFERENCES carts (id, user_id),
    FOREIGN KEY (user_id, address_id) REFERENCES addresses (user_id, id),
    UNIQUE (id, cart_id, user_id, total_paise, cart_version, confirmed_at)
);
CREATE INDEX previews_by_cart ON order_confirmations (cart_id, issued_at DESC);

-- One order per cart, even if two previews were issued. No separate consumed flag.
CREATE TABLE orders (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid NOT NULL,
    cart_id uuid UNIQUE NOT NULL,
    cart_version bigint NOT NULL,
    restaurant_id text NOT NULL,
    confirmation_id uuid UNIQUE NOT NULL,
    total_paise bigint NOT NULL CHECK (total_paise > 0),
    delivery_city text NOT NULL REFERENCES cities,
    delivery_address text NOT NULL CHECK (btrim(delivery_address) <> ''),
    delivery_lat latitude NOT NULL,
    delivery_lng longitude NOT NULL,
    eta_minutes integer NOT NULL CHECK (eta_minutes > 0),
    confirmed_at timestamptz NOT NULL,
    extra_confirmed_at timestamptz,
    placed_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    CHECK (confirmed_at <= placed_at),
    CHECK (total_paise <= 200000 OR extra_confirmed_at IS NOT NULL),
    CHECK (extra_confirmed_at > confirmed_at AND extra_confirmed_at <= placed_at),
    FOREIGN KEY (cart_id, restaurant_id, cart_version) REFERENCES carts (id, restaurant_id, version),
    FOREIGN KEY (confirmation_id, cart_id, user_id, total_paise, cart_version, confirmed_at)
        REFERENCES order_confirmations (id, cart_id, user_id, total_paise, cart_version, confirmed_at),
    UNIQUE (id, restaurant_id)
);
CREATE INDEX order_history ON orders (user_id, placed_at DESC);

CREATE TABLE order_items (
    order_id uuid,
    dish_id text,
    restaurant_id text NOT NULL,
    dish_name text NOT NULL,
    quantity integer NOT NULL CHECK (quantity > 0),
    unit_price_paise bigint NOT NULL CHECK (unit_price_paise > 0),
    PRIMARY KEY (order_id, dish_id),
    FOREIGN KEY (order_id, restaurant_id) REFERENCES orders (id, restaurant_id),
    FOREIGN KEY (restaurant_id, dish_id) REFERENCES dishes (restaurant_id, id)
);

-- Sequence numbers make replay deterministic even with identical timestamps.
CREATE TABLE order_status_history (
    order_id uuid REFERENCES orders,
    sequence_no smallint CHECK (sequence_no >= 1),
    status text NOT NULL CHECK (status IN (
        'PLACED', 'ACCEPTED', 'PREPARING', 'OUT_FOR_DELIVERY', 'DELIVERED', 'CANCELLED'
    )),
    occurred_at timestamptz NOT NULL,
    PRIMARY KEY (order_id, sequence_no),
    UNIQUE (order_id, status),
    CHECK ((sequence_no = 1) = (status = 'PLACED'))
);

CREATE TABLE conversation_sessions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid NOT NULL REFERENCES user_profiles ON DELETE CASCADE,
    cart_id uuid,
    state text NOT NULL DEFAULT 'idle' CHECK (state IN (
        'idle', 'clarifying', 'recommending', 'editing', 'awaiting_confirmation',
        'awaiting_extra_confirmation', 'tracking', 'closed'
    )),
    preferences jsonb NOT NULL DEFAULT '{}' CHECK (jsonb_typeof(preferences) = 'object'),
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (cart_id, user_id) REFERENCES carts (id, user_id)
);
CREATE INDEX conversations_by_user ON conversation_sessions (user_id, created_at DESC);

CREATE TABLE messages (
    session_id uuid REFERENCES conversation_sessions ON DELETE CASCADE,
    sequence_no bigint CHECK (sequence_no > 0),
    sender text NOT NULL CHECK (sender IN ('user', 'genie', 'tool')),
    body text NOT NULL CHECK (btrim(body) <> ''),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (session_id, sequence_no)
);
