# TicketStorm Requirements

TicketStorm is an event ticketing backend built for flash sales: thousands of buyers competing for a few hundred seats in the same minute. The one thing it must never do is sell the same seat twice.

**Target:** 500 seats, 1,000 buyers arriving at once, zero oversells, sale p95 under 500 ms on one 4-vCPU instance. *(Amended 2026-12-20; see [Amendments](#amendments).)*

## Users

- **Buyer:** browses events, holds seats, pays, receives tickets, joins waitlists.
- **Organizer:** creates events, venues and seat maps, sets price tiers and sale windows, views sales.
- **Admin:** moderates content, monitors the system, handles refunds.

## Functional requirements

### Must

- **FR-1 Event catalog.** Organizers manage events, venues, seat maps, price tiers and sale windows. Buyers browse and search events with PostgreSQL full-text search. Results are paginated and cached, and the cache is invalidated when an event changes.
- **FR-2 Seat holds.** Selecting seats places a hold in Redis for five minutes by default. Held seats are unavailable to other buyers, but a hold does not guarantee the sale; checkout re-checks the seat in PostgreSQL. Multi-seat holds are all or nothing, a hold is extended once when payment starts, and expired holds are released automatically.
- **FR-3 Checkout without oversells.** Only held seats can be purchased, and PostgreSQL decides every sale. Pessimistic (`SELECT ... FOR UPDATE`), optimistic (`@Version` with retry) and conditional (one atomic `UPDATE ... WHERE status = 'AVAILABLE'` statement) strategies are implemented behind a configuration flag and benchmarked against each other. *(Amended 2026-12-20; see [Amendments](#amendments).)*
- **FR-4 Payment.** Checkout authorizes the payment with a mock payment provider, a separate service, and captures it after the sale is committed. Every call carries an idempotency key. Declines, timeouts with an unknown outcome, and authorizations that were never captured are all handled.
- **FR-5 Orders and tickets.** An order is created as `PENDING` before payment and becomes `CONFIRMED` when the sale commits. Tickets with random, unguessable codes are issued only after the payment is captured. Order states: `PENDING`, `CONFIRMED`, `FAILED`, `EXPIRED`, `REFUNDED`.
- **FR-6 Order and payment consistency.** Payment and seat confirmation are coordinated inside checkout: a failed seat confirmation voids the authorization, and a capture that keeps failing reverses the sale. If ticket issuance keeps failing after the payment was captured, the buyer is refunded. Events leave the application through a transactional outbox.
- **FR-7 Waitlist.** Buyers can join the waitlist of a sold-out event. When a hold expires or an order is cancelled, the next buyer in line gets a fresh timed hold.
- **FR-8 Notifications.** Buyers receive an email when their payment is captured and when they are promoted from a waitlist.
- **FR-9 Authentication and authorization.** Login through Keycloak (OIDC), with buyer, organizer and admin roles. Organizers can only manage their own events.
- **FR-10 Rate limiting.** Hold and checkout endpoints are limited per user and per IP, and each user can hold only a fixed number of seats per event.

### Should

- **FR-11 Refunds and cancellation.** A seat is released only after its refund is confirmed, and the original sale stays on record. Releasing a seat triggers the waitlist.
- **FR-12 Organizer dashboard.** Sales figures and top events for each organizer.
- **FR-13 Ticket check-in.** Scanning and validating tickets at the venue, built as a module that can later become its own service.

### Out of scope

Elasticsearch, a service mesh, a workflow engine such as Temporal, a frontend, multi-region deployment, a real payment provider, and a visual seat map editor.

## Non-functional requirements

- **NFR-1 Correctness under contention.** Zero oversells with 1,000 buyers arriving at once and 500 seats in a k6 spike test. *(Amended 2026-12-20; see [Amendments](#amendments).)* Correctness comes before every latency target.
- **NFR-2 Latency.** Hold and checkout during a spike: p95 under 500 ms, p99 under 1 s. Catalog reads with a warm cache: p95 under 200 ms.
- **NFR-3 Published results.** k6 reports for baseline, spike and 30-minute soak tests are kept in the repository, each with the hardware it ran on and the procedure to reproduce it.
- **NFR-4 Resilience.** An outage of the payment provider stays contained: requests fail fast with a clear error, buyers keep their holds until they expire, and the system recovers on its own when the provider comes back.
- **NFR-5 Observability.** Metrics in Prometheus, logs in Loki and traces in Tempo, covering the application, the payment provider and Kafka. Grafana dashboards for the golden signals, and alerts for any oversell, latency breaches and an open circuit breaker.
- **NFR-6 Idempotency.** Payment calls and every Kafka consumer are idempotent.
- **NFR-7 Testability.** Integration tests run against real PostgreSQL, Redis, Kafka and Keycloak in Testcontainers. A multi-threaded test proves the checkout cannot oversell before any load test runs.
- **NFR-8 Portability.** Docker Compose for development, Kubernetes manifests for a local kind cluster, multi-stage images, and secrets kept out of the code.
- **NFR-9 Migrations.** Every schema change goes through Flyway; Hibernate never creates or alters tables in production.
- **NFR-10 Documentation.** Architecture decision records in `docs/adr`, an OpenAPI specification, and `.http` request files.

## Modules

The application is a Spring Modulith modular monolith. Modules marked ⚡ are the first candidates for extraction into separate services.

| Module | Responsibility | |
|---|---|---|
| `catalog` | Events, venues, seat maps, price tiers | ⚡ read-heavy |
| `inventory` | Seat state, holds, locking | the concurrency core |
| `ordering` | Orders and their state machine | |
| `payments` | Payment provider client, idempotency | ⚡ already calls a separate service |
| `waitlist` | Waitlist queues and promotion | |
| `notification` | Email | ⚡ first extraction |
| `checkin` | Ticket scanning and validation | ⚡ spikes on event day |
| `identity` | Keycloak integration, role mapping | |
| `edge` | Rate limiting, authentication filters | infrastructure, not a business module |

The mock payment provider is a separate deployable from the start.

## Technology

| Technology | Used for | Decision |
|---|---|---|
| Java 21 with virtual threads, Spring MVC | Request handling | [ADR-002](adr/ADR-002-virtual-threads-over-webflux.md) |
| Spring Boot, Spring Modulith | Application structure and module boundaries | [ADR-001](adr/ADR-001-modular-monolith-over-microservices.md) |
| PostgreSQL, Flyway | Seat state, orders, payments, schema migrations | [ADR-003](adr/ADR-003-postgresql-source-of-truth-for-seats.md), [ADR-007](adr/ADR-007-business-logic-out-of-database.md) |
| Redis | Seat holds, catalog cache, rate limits | [ADR-004](adr/ADR-004-redis-seat-holds.md) |
| Kafka with a transactional outbox | Post-sale events | [ADR-005](adr/ADR-005-kafka-excluded-from-purchase-path.md) |
| Resilience4j | Calls to the payment provider | [ADR-006](adr/ADR-006-resilience4j-at-payment-boundary.md) |
| Keycloak | Login and tokens | |
| Testcontainers, k6 | Integration and load testing | |
| Prometheus, Grafana, Loki, Tempo | Metrics, dashboards, logs, traces | [ADR-008](adr/ADR-008-modulith-observation-off.md) |
| GitHub Actions, GHCR, kind | CI, container images, local Kubernetes | |

## Amendments

### 2026-12-20: Target and third checkout strategy

- **Target and NFR-1.** The original 10,000 buyers was set before anything was measured. The benchmark showed that the purchase path is limited by the application's CPU, so 10,000 buyers arriving at once can't be served within 500 ms by one small instance. The target is now what one 4-vCPU instance was measured to handle: 1,000 buyers at once, sale p95 471 ms, zero oversells ([results](../k6/results/2026-12-19-azure-sale-latency-1000.md)).
- **FR-3.** A third strategy sells seats with one statement that locks them in seat order, updates only available seats and inserts the allocations. It holds the row lock for less time than the other two and is the default (ADR-003).

