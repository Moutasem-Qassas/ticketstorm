# TicketStorm

An event ticketing backend built for flash sales: thousands of buyers competing for a few hundred seats in the same minute, and not a single seat sold twice.

> **Target:** 500 seats, 10,000 concurrent buyers, zero oversells, p95 checkout under 500 ms.

## Status

The design is done: requirements, seven architecture decision records, the end-to-end purchase flow and a container diagram. Implementation is starting.

## How it works

- **Modular monolith.** Spring Modulith with module boundaries checked by the build, and clear seams for moving modules out later.
- **PostgreSQL decides every sale.** Pessimistic and optimistic locking are both implemented behind a flag and benchmarked against each other. A partial unique index rejects a double sale even if the locking code is wrong.
- **Seat holds in Redis.** Atomic Lua claims keep buyers off contested seats, holds expire on their own, and a sweeper reliably detects expiry instead of relying on keyspace notifications.
- **Authorize, then capture.** No money is taken without a seat, and no ticket exists without captured money.
- **Kafka only after the sale.** Post-sale events leave through a transactional outbox, ordered per order, with idempotent consumers.
- **Resilience4j at the payment boundary only,** with separate circuit breakers and bulkheads for authorize and capture.

## Stack

Java 21 (virtual threads) · Spring Boot · Spring Modulith · PostgreSQL · Flyway · Redis · Kafka · Keycloak · Resilience4j · Testcontainers · k6 · Prometheus · Grafana · Loki · Tempo · Docker · kind · GitHub Actions

## Documentation

| Document | What it covers |
|---|---|
| [Requirements](docs/requirements.md) | Functional and non-functional requirements, modules, technology |
| [Purchase flow](docs/purchase-flow.md) | One purchase end to end, with transaction boundaries and failure handling |
| [Container and deployment view](docs/c4-container.md) | The deployable parts, where they run, and how they communicate |
| [ADR-001](docs/adr/ADR-001-modular-monolith-over-microservices.md) | Modular monolith over microservices |
| [ADR-002](docs/adr/ADR-002-virtual-threads-over-webflux.md) | Virtual threads over WebFlux |
| [ADR-003](docs/adr/ADR-003-postgresql-source-of-truth-for-seats.md) | PostgreSQL as the source of truth for seat state |
| [ADR-004](docs/adr/ADR-004-redis-seat-holds.md) | Redis for seat holds |
| [ADR-005](docs/adr/ADR-005-kafka-excluded-from-purchase-path.md) | Kafka stays out of the purchase path |
| [ADR-006](docs/adr/ADR-006-resilience4j-at-payment-boundary.md) | Resilience4j only at the payment boundary |
| [ADR-007](docs/adr/ADR-007-business-logic-out-of-database.md) | Business logic stays out of the database |

## Benchmarks

None yet. Each published result will come with its k6 scenario, the hardware it ran on, and one command to reproduce it.
