# Twiggy Genie

A food ordering project for India AI Open, Round 2. Genie will interpret requests with deterministic rules and call the same authenticated MCP tools as external clients. The project requires no model or paid service.

## Scope

- Serve the supplied six-city menu with the original restaurant and dish IDs.
- Keep dietary and allergen restrictions in force during search, cart edits and checkout.
- Require a fresh preview and explicit confirmation before placing an order.
- Simulate delivery status and measure outcomes against the supplied intents.

## Project status

Design stage. The planned stack is Java 21, Spring Boot, PostgreSQL and React with TypeScript. The commerce API, MCP endpoint and web app are still to be built.

The catalogue comes from the [challenge dataset](https://d2ufls9ug2ki79.cloudfront.net/uploaded/1797832421911-twiggy_genie_v1.zip). Allergen checks use the supplied declarations. The dataset does not cover kitchen cross-contact.
