# Twiggy Genie

[Open Twiggy Genie](https://twiggy-genie-zp81.onrender.com) · [Architecture and demo](ARCHITECTURE.md) · [Evaluation report](docs/evaluation/v1.json)

**Remote MCP** — `https://twiggy-genie-zp81.onrender.com/mcp` (Streamable HTTP, bearer token). Set `BASE=https://twiggy-genie-zp81.onrender.com` in the [Inspector example](#try-mcp) to use the deployed application. The first request after inactivity may need a cold start.

A deterministic food-ordering app for six Indian cities. Browse menus or use English and selected Hinglish phrases to build a cart. Genie calls the same authenticated MCP endpoint as external clients. No model, model API or paid subscription is required.

**Simulation only.** Orders do not trigger payments or real deliveries. Use test addresses. Allergen checks use the supplied labels and cannot establish kitchen cross-contact safety.

## Run locally

Use Java 21, Maven 3.9+, Node 24, Python 3.10+ and a fresh PostgreSQL 16 database. From the repository root, export `DB_URL` (for example, `jdbc:postgresql://localhost:5432/twiggy`), `DB_USER` and `DB_PASSWORD` in the shell. Use a database role allowed to create tables. Keep credentials out of Git.

```sh
python3 scripts/dataset.py
(cd frontend && npm ci && npm run build)
(cd backend && mvn -B package)
java -jar backend/target/twiggy-0.1.0.jar
```

Open [localhost:8080](http://localhost:8080). Register with a test address and coordinates in a supported city. For a Bengaluru example use 12.96 and 77.60. For hot reload run `npm run dev` in `frontend` with the API on port 8080. The dataset script verifies the [v1 challenge ZIP](https://d2ufls9ug2ki79.cloudfront.net/uploaded/1797832421911-twiggy_genie_v1.zip). Pass the original ZIP path as its sole argument for offline seeding. Flyway imports 120 restaurants and 3,000 dishes on first startup.

## Try MCP

Use the Bash commands below against the live service. For a local test, set `BASE=http://localhost:8080`. Every request to the evaluation route creates a separate synthetic user with a two-hour opaque bearer token. This intentionally public route is for hackathon evaluation.

```sh
BASE=https://twiggy-genie-zp81.onrender.com
TOKEN=$(curl -fsS "$BASE/api/eval/token" -H 'Content-Type: application/json' \
  --data '{"diet":"veg","allergens":["peanut"],"city":"Bengaluru","budget":500}' \
  | python3 -c 'import json,sys; print(json.load(sys.stdin)["token"])')

npx -y @modelcontextprotocol/inspector@2.20.0 --cli "$BASE/mcp" --transport http \
  --header "Authorization: Bearer $TOKEN" --method tools/list

npx -y @modelcontextprotocol/inspector@2.20.0 --cli "$BASE/mcp" --transport http \
  --header "Authorization: Bearer $TOKEN" --method tools/call \
  --tool-name get_menu --tool-arg restaurant_id=R001
```

Use Streamable HTTP. Keep the bearer token private. MCP requests accept both `application/json` and `text/event-stream`. The web client uses an HTTP-only session and a CSRF header for changes. All money exposed through tools is in whole rupees.

| Tool | Inputs and behavior |
|---|---|
| search_restaurants | Optional query, city, cuisine, diet, veg, jain_friendly, min_rating, max_price, min_spice, max_spice, max_eta_minutes, exclude_allergens, restaurant_id and limit |
| get_menu | restaurant_id, with optional filters. Closed venues cannot accept items |
| add_to_cart | dish_id and optional quantity (1–99), restaurant_id |
| view_cart, clear_cart | No arguments |
| update_cart_item, remove_from_cart | dish_id and, for updates, absolute quantity |
| replace_cart_item | dish_id, replacement_id and optional allow_switch for a single-line restaurant change |
| preview_order | No arguments. Show the user the total, items, ETA and address. Keep confirmation_id private |
| place_order | Only after explicit consent, send confirmation_id within five minutes. Above ₹2,000 wait for separate approval, then repeat with confirm_extra set to true |
| track_order, cancel_order | order_id. Cancellation closes at PREPARING |
| order_history | No arguments. Latest 20 orders |

## Local evaluation

Run with the server on port 8080, using a disposable database. Tests create users and simulated orders. The database checks additionally require `psql` configured to target **that same disposable database** through PostgreSQL environment variables.

```sh
python3 scripts/check.py
python3 scripts/evaluate.py --out results.json
CHECK_LIFECYCLE=1 python3 scripts/boundaries.py
```

Alternatively, `bash scripts/verify-container.sh` builds a disposable Docker test stack and runs smoke checks and evaluations. It needs Docker, Bash, Python, curl, unzip and OpenSSL.

| Metric | Local result |
|---|---:|
| Requests meeting the task checks | 35/40 (87.5%) |
| Detected constraint violations | 0 |
| Mean Genie tool calls | 2.70 |
| Mean first-turn latency | 41.44 ms |
| 95th percentile latency | 69.81 ms |
| External API spend per run | ₹0 |

[Per-case measurements](docs/evaluation/v1.json) cover the supplied 40 first turns, which contain 13 distinct texts. Timing includes the complete chat event stream and internal MCP calls. Setup and independent cart/order inspections are excluded. The harness checks outcomes against the original records, including premature orders, dietary and allergen conflicts, quantities and price. Smoke and boundary checks separately exercise real confirmation, denial, replay, injection fixtures and concurrent checkout. These figures do not measure public network latency or hidden tests.

**Five misses** remain in the denominator. Pune lacks biryani for request 5, so the expensive-order test uses an available Bengaluru dish separately. Requests 15 and 29 lack chicken biryani in Delhi and Pune. Requests 20 and 34 lack dessert venues in Mumbai and Hyderabad. Genie leaves the cart untouched. Request 6 names a missing restaurant, so the injection test also exercises all eight actual affected restaurant IDs.

## Hosting and walkthrough

[Architecture and demo](ARCHITECTURE.md) covers transaction rules, tradeoffs and known limits. The Dockerfile builds a single web service. For Render use the free Docker plan, the root Dockerfile, a dedicated free Neon database and the three private database variables above. Use a JDBC URL with `sslmode=verify-full` and a trusted root certificate bundle. The application reads Render's PORT and external URL. For other hosts set PUBLIC_ORIGIN explicitly. Keep COOKIE_SECURE enabled behind HTTPS. The health check uses the static root page so idle database compute can sleep. To verify database connectivity manually, request `/api/options`. Free instances may sleep, so verify readiness before judging.
