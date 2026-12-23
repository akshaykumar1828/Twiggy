# PostgreSQL design

These drafts define the database contract for review. They live outside the Flyway migration path. The application, API authorization and concurrency tests are separate milestones.

## Relationships

```mermaid
erDiagram
    USERS ||--o| USER_PROFILES : has
    USERS ||--o{ ACCESS_TOKENS : owns
    USER_PROFILES ||--o{ ADDRESSES : saves
    CITIES ||--o{ ADDRESSES : locates
    USER_PROFILES ||--o{ USER_ALLERGENS : avoids
    ALLERGENS ||--o{ USER_ALLERGENS : identifies
    CITIES ||--o{ RESTAURANTS : contains
    RESTAURANTS ||--o{ DISHES : serves
    DISHES ||--o{ DISH_ALLERGENS : declares
    ALLERGENS ||--o{ DISH_ALLERGENS : identifies
```

```mermaid
erDiagram
    USER_PROFILES ||--o{ CARTS : owns
    RESTAURANTS ||--o{ CARTS : supplies
    CARTS ||--o{ CART_ITEMS : contains
    DISHES ||--o{ CART_ITEMS : selects
    CARTS ||--o{ ORDER_CONFIRMATIONS : previews
    ADDRESSES ||--o{ ORDER_CONFIRMATIONS : targets
    ORDER_CONFIRMATIONS ||--o| ORDERS : authorizes
    CARTS ||--o| ORDERS : produces
    ORDERS ||--|{ ORDER_ITEMS : snapshots
    DISHES ||--o{ ORDER_ITEMS : identifies
    ORDERS ||--|{ ORDER_STATUS_HISTORY : records
    USER_PROFILES ||--o{ CONVERSATION_SESSIONS : starts
    CARTS o|--o{ CONVERSATION_SESSIONS : links
    CONVERSATION_SESSIONS ||--o{ MESSAGES : contains
```

The diagram shows required business relationships. The checkout transaction must create at least one order item and the initial status. Foreign keys alone cannot require those child rows.

## Data conventions

- [Profiles and catalogue](01_profiles_and_catalogue.sql) keeps the upstream IDs as text. Convert rupees to integer paise at input and back at the API boundary. Use timezone-aware event timestamps and local India time for restaurant hours. Closing earlier than opening means overnight service. The v1 simulator uses the supplied open flag as its availability authority.
- Preserve all spice levels from 0 to 5. The sample has 430 zeroes. Treat descriptions as untrusted display text. Only structured fields influence selection.
- Use the mean restaurant coordinates per city as an explicit estimate for city-only evaluation profiles. Show the estimate label in previews. Normal checkout requires a delivery address. Never infer a street address from a city.
- Vegetarian users can select veg dishes. Jain users additionally require the Jain flag. Eggetarian allows veg and egg. Nonveg permits all three food types. Check allergen overlap independently. Reject unsupported restrictions instead of dropping them.
- [Checkout and chat](02_checkout_and_chat.sql) assumes one active, single-restaurant cart per user. A restaurant change requires an explicit switch. Keep prices, names and delivery details on the order so edits to live data cannot rewrite purchase history.
- Store only digests for bearer tokens and external confirmation secrets. Never copy those secrets into messages or preference JSON. Validate preferences against a closed set of fields and keep identity and permissions out of it.

## Transaction boundaries for implementation

1. **Register or issue an evaluation token.** Create the user, profile, restrictions and address together. Evaluation accounts have no login credentials. Scope all reads and writes to the authenticated owner, including child rows reached through carts, orders and sessions.
2. **Edit.** Lock the profile, then the active cart, in that order. Increment the profile version for address, diet, allergen or budget changes. Increment the cart version for every item change. Invalidate pending previews on either edit. Freeze the final cart version at checkout.
3. **Preview.** Recheck the menu and open flag, constraints, address, prices and ETA. Record the versions, total and expiry. Return an opaque confirmation ID. The proposed lifetime is five minutes. An edit requires another preview.
4. **Confirm.** Lock the profile, cart and preview in order. Match the digest and owner. Reject expired, invalidated or already used previews. Record explicit approval on the server. Above ₹2,000, require a second distinct approval event. The timestamp constraint checks ordering only. The service must validate the actual user actions.
5. **Place.** In one transaction, recheck expiry against the current clock, versions, eligibility, price, address and ETA. Insert the order, snapshot lines and append PLACED. Close the cart and invalidate sibling previews. Any failure rolls back the entire checkout. Unique cart and confirmation references prevent duplicate purchases.
6. **Advance or cancel.** Lock the order before reading its latest event. Enforce the allowed transition and append the next sequence number. Both DELIVERED and CANCELLED are terminal. Use persisted timestamps to catch up after restarts. Publish updates only after commit.

## Verify the draft

Use a disposable PostgreSQL database with permission to create a schema. Extract the [v1 dataset](https://d2ufls9ug2ki79.cloudfront.net/uploaded/1797832421911-twiggy_genie_v1.zip) and run the following from the directory containing both CSV files. Replace the database name and path as needed.

```sh
psql -X -d twiggy_test -f /path/to/Twiggy/docs/database/verify.sql
```

[The check](verify.sql) creates an isolated schema inside a transaction, loads the CSVs, exercises a checkout and checks ten rejected writes. It stops on unexpected SQL errors and rolls back after success. The SQL files are resolved relative to the check script. The CSV paths are relative to the current directory.

These checks cover database constraints. They do not exercise HTTP authentication, user consent, simultaneous transactions, the ordering simulator or the 40 conversational intents.
