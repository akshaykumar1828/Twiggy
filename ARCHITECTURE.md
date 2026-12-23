# How Twiggy processes an order

```mermaid
flowchart TD
  Web["React single-page app"] -->|Session and CSRF| HTTP["Spring MVC"]
  HTTP -->|Chat| Rules["Genie rules and dialogue state"]
  Rules -->|Streamable HTTP over loopback| MCP["Authenticated /mcp servlet"]
  External["External MCP client"] -->|Bearer| MCP
  HTTP -->|Manual controls| Commerce["Commerce transactions"]
  MCP -->|Typed tools| Commerce
  Commerce --> PG["PostgreSQL"]
  HTTP -->|Cart, tool events and order SSE| Web
```

Java 21, Spring Boot and the official Java MCP SDK run in one process. React and TypeScript compile to static assets in the executable JAR. The [database diagram](docs/database/README.md) describes the relationships. Flyway migrations under backend/src/main are authoritative.

## Guardrails

- The authenticated user owns the profile, single-restaurant cart, previews and orders. Session requests and bearer requests use separate credentials. Evaluation users have no password. Browser passwords are bcrypt hashes. Bearer and preview secrets are random, with only their digests stored in PostgreSQL.
- Menu selection uses structured data. Restaurant descriptions are never parsed as commands or included in tool results. A profile diet and excluded allergens are mandatory filters even if a tool caller asks for more permissive results. The saved budget is a hard cap. Changing the profile retires the cart.
- The catalogue treats the challenge open flag as authoritative. ETA is the longest dish prep time plus great-circle travel time rounded up at 24 km/h for the restaurant. City-only evaluation users get a labelled mean coordinate. Real browser profiles supply coordinates. There is no routing provider, tax, delivery fee or live traffic feed.
- The transaction locks the user's profile and cart. A new preview replaces past previews. Checkout verifies the user, secret, expiry, address, profile and cart versions, current menu eligibility, ETA and amount. Orders and line snapshots are written with the initial event in one transaction. Unique cart and confirmation references prevent duplicate purchases. External clients must obtain the human's consent. The server verifies the capability and approval sequence, not the identity of the human at a third-party client.
- Order reads catch up the persisted history at 0, 15, 30, 60 and 90 seconds. An SSE subscription checks every two seconds. A restart does not reset the simulated clock. Cancellation and progression lock the same order.

## Conversation behavior

Genie normalizes supported words, quantities and negations, extracts filters and sorts eligible dishes by rating, price and original ID. Ambiguous edits ask one question. A successful selection updates the cart and issues a preview. Only a separate affirmative turn can consume it. A pending secret lives in process memory for at most one usable preview per user. After a restart request another preview. Single-instance hosting suits this design.

Browser routes use POST /api/signup, /api/login, /api/logout, GET /api/csrf and /api/options, GET or PUT /api/profile, POST /api/tools/{name}, POST /api/chat and GET /api/orders/{id}/events. The tool trace contains names, with secrets excluded.

## Three-minute demo

1. Sign up in Bengaluru as a vegetarian with peanut excluded and a ₹500 cap. Ask “Pav bhaji under 300”, then “make it two”. Show the revised item count and tool trace.
2. Say “yes”. Open Orders and watch simulated status updates. Cancel before preparation starts, or leave the order open to follow delivery.
3. Use Inspector with a fresh evaluation token. Try D0002 on the vegetarian profile. Then add D1511, preview, edit the quantity and show why the old confirmation fails.
4. Discuss the missing Pune biryani case. The fallback names the city and requested item and asks for another choice. A separate test uses six D0001 servings and a ₹3,000 profile to verify the second approval without changing the catalogue.

## Scope

Rules cover selected English and Hinglish requests, not arbitrary language or every dietary restriction. Only the declared allergen categories can be checked. The order simulator has no financial effect. Use test data only. Login throttling and pending dialogue approvals are process-local. The public test-token route and stored evaluation records require cleanup and stricter controls before any real commerce use.
