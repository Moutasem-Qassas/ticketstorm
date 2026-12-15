# TicketStorm: C4 Container and Deployment View

TicketStorm's deployable parts, what each one does, and how they talk to each other. For one request moving through them step by step, see the [purchase flow](purchase-flow.md).

This combines the C4 container and deployment views in one picture: the containers, and the local kind cluster they run in. The application runs as at least two replicas, so the multi-instance behavior in the ADRs, like the hold sweeper and outbox resubmission, runs for real.

## Diagram

```mermaid
flowchart TB
    users(["Buyers, organizers, admins<br/>[Person]"])
    k6(["k6 load generator<br/>[Test tool]"])

    subgraph cluster["kind cluster"]
        direction TB
        ingress["Ingress<br/>[ingress-nginx]<br/>Routes external traffic"]
        keycloak["Keycloak<br/>[Identity provider]<br/>OIDC login, token issuing"]

        subgraph appbox["2+ replicas"]
            app["TicketStorm app<br/>[Spring Boot, Java 21, Spring Modulith]<br/>catalog · inventory · ordering · payments<br/>waitlist · notification · checkin · identity · edge"]
        end

        psp["Mock PSP<br/>[Spring Boot, separate deployable]<br/>Authorize, capture, void"]

        pg[("PostgreSQL 18<br/>[Database]<br/>Seat state, allocations, orders,<br/>payments, event publication registry")]
        redisHolds[("Redis: holds<br/>[noeviction]<br/>Holds, expiry index,<br/>per-user limits, rate limits")]
        redisCache[("Redis: cache<br/>[allkeys-lru]<br/>Catalog cache-aside")]
        kafka[["Kafka<br/>[KRaft]<br/>Order lifecycle topic,<br/>dead-letter topics"]]
        mailpit["Mailpit<br/>[SMTP, dev only]"]

        exporters["Infrastructure exporters<br/>[postgres_exporter · redis_exporter · kafka_exporter]<br/>Expose PostgreSQL, Redis and Kafka metrics"]
        obs["Observability<br/>[Prometheus · Loki · Tempo · Grafana · Alloy]<br/>Metrics, logs, traces, dashboards, alerts"]
    end

    users -->|"HTTPS / JSON, OIDC login"| ingress
    k6 -->|"HTTPS / JSON, load tests"| ingress

    ingress -->|"HTTP, API"| app
    ingress -->|"HTTP, login pages"| keycloak
    app -->|"HTTPS, signing keys, cached"| keycloak
    app -->|"HTTP / JSON, idempotency keys, Resilience4j"| psp
    app -->|"JDBC, HikariCP"| pg
    app -->|"RESP, Lua scripts"| redisHolds
    app -->|"RESP"| redisCache
    app -->|"Publishes through the outbox"| kafka
    kafka -->|"Consumed by ticketing, notification,<br/>waitlist, dashboard"| app
    app -->|"SMTP"| mailpit

    app -.->|"metrics, traces, logs"| obs
    psp -.->|"metrics, traces, logs"| obs
    exporters -.->|"metrics"| obs

    classDef person fill:#08427b,stroke:#052e56,color:#fff
    classDef container fill:#1168bd,stroke:#0b4884,color:#fff
    classDef store fill:#438dd5,stroke:#2e6295,color:#fff
    classDef external fill:#999999,stroke:#6b6b6b,color:#fff
    class users person
    class k6 external
    class app,psp,ingress,keycloak,mailpit,obs,exporters container
    class pg,redisHolds,redisCache,kafka store
```

## Containers

| Container | Technology | Responsibility | Governed by |
|---|---|---|---|
| Ingress | ingress-nginx | Entry point into the cluster; routes API traffic to the application and login traffic to Keycloak | NFR-8 |
| TicketStorm app | Spring Boot, Java 21 with virtual threads, Spring Modulith | All business modules in one deployable with enforced boundaries; runs the purchase path, post-sale consumers, the hold sweeper and the reconciliation job | ADR-001, ADR-002 |
| Mock PSP | Spring Boot, separate deployable | Simulates a payment provider: authorize, capture, void, with idempotency keys and injectable latency and failures | ADR-005, ADR-006 |
| PostgreSQL | PostgreSQL 18, Flyway migrations | Decides seat ownership; also stores orders, payments and the event publication registry | ADR-003, ADR-007 |
| Redis: holds | Redis, `noeviction` | Seat holds, sold-seat markers, expiry index, per-user hold limits and rate-limit buckets; nothing here may be evicted | ADR-004, FR-10 |
| Redis: cache | Redis, `allkeys-lru` | Catalog cache-aside; safe to evict | FR-1 |
| Kafka | Kafka, KRaft mode | Post-sale events: the order lifecycle topic keyed by order ID, plus dead-letter topics. For now the app both produces (through the outbox) and consumes them | ADR-005 |
| Keycloak | Keycloak | OIDC login and token issuing; the app validates JWTs locally with cached signing keys | FR-9 |
| Mailpit | Mailpit | Captures outgoing email in development | FR-8 |
| Prometheus, Loki, Tempo, Grafana, Alloy | Grafana stack | Metrics, logs and traces, dashboards and alerts | NFR-5 |
| Infrastructure exporters | postgres_exporter, redis_exporter, kafka_exporter | Expose PostgreSQL, Redis and Kafka metrics, such as connections, lock waits, memory and consumer lag, for Prometheus to scrape | NFR-5 |

## Extraction seams

The application is one deployable today. These modules are the first candidates to move out, since each already talks to the rest through events or a network call:

| Module | Why it extracts cleanly | Next home |
|---|---|---|
| `notification` | Consumes only Kafka events | Separate consumer service |
| `payments` | Already calls the Mock PSP over the network; capture listens to `SaleConfirmed` | Payment service, receiving events through Kafka |
| `checkin` | Quiet for weeks, spikes on event day at the doors | Independently scaled check-in service |
| `catalog` | Read-heavy, served mostly from cache | Read service with its own scaling |

When a module moves out, its events go through Kafka with `@Externalized` and its tables go with it. Guarantees that can't span services, like the one-owner-per-seat index, already sit inside a single module (ADR-001, ADR-003).
