# TicketStorm

An event ticketing backend built for flash sales: thousands of buyers competing for a few hundred seats in the same minute, and not a single seat sold twice.

> **Target:** 500 seats, 1,000 buyers arriving at once, zero oversells, sale p95 under 500 ms on one 4-vCPU instance.
>
> **Measured:** sale p95 471 ms (median of 10 runs, 8 of them under 500 ms), zero oversells in every run ([results](k6/results/2026-12-19-azure-sale-latency-1000.md)).
>
> **Sustained:** at least 900 buyers/s with sale p95 27 ms, and 30 minutes at 700 buyers/s with zero oversells and no slowdown on the server ([results](k6/results/2026-12-21-azure-capacity-soak.md)).

## Status

The inventory module is implemented: seat holds in Redis and checkout in PostgreSQL with three locking strategies, benchmarked on Azure. Payment, orders, tickets and the other modules are next.

## How it works

- **Modular monolith.** Spring Modulith with module boundaries checked by the build, and clear seams for moving modules out later.
- **PostgreSQL decides every sale.** Pessimistic, optimistic and single-statement conditional strategies sit behind a flag and are benchmarked against each other; conditional is the default. A partial unique index rejects a double sale even if the locking code is wrong.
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
| [ADR-008](docs/adr/ADR-008-modulith-observation-off.md) | Spring Modulith module observation turned off |

## Benchmarks

- [Sale latency: locking strategy and observability, 1,000 buyers, Azure (2026-12-19)](k6/results/2026-12-19-azure-sale-latency-1000.md): sale p95 471 ms, 0 oversold
- [Sustained load: capacity and a 30-minute soak, Azure (2026-12-21)](k6/results/2026-12-21-azure-capacity-soak.md): at least 900 buyers/s with sale p95 27 ms; 30 min at 700 buyers/s, 0 oversold

How the tests run: [k6/README.md](k6/README.md).
