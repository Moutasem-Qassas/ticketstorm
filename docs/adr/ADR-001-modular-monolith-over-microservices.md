# ADR-001: Modular Monolith over Microservices

## Status
Accepted

## Context
TicketStorm has to sell a limited number of seats to thousands of buyers at once without ever selling a seat twice. The system covers several distinct areas: the catalog, seat inventory, orders, payments, waitlists, notifications and identity.

A few things shape how it should be structured:

- **Correctness depends on local transactions.** The sale of a seat must be decided in one place, in one transaction.
- **One developer builds and runs it.** Microservices mostly solve the problem of many teams working on one system, and that problem doesn't exist here.
- **Some parts will need to become services later.** Notifications and check-in, for example, scale very differently from checkout. The boundaries between areas should be clean enough that pulling one out doesn't mean rewriting it.

## Decision
TicketStorm is a modular monolith built with Spring Modulith.

Modules talk to each other only through each module's public API, for direct calls, and through application events, for anything that reacts to a change. A module may not use another module's internal classes or tables.

**Code boundaries are checked by the build.** A test calls `ApplicationModules.of(TicketStormApplication.class).verify()`, which fails the build if one module reaches into another's internals. Separately, `@ApplicationModuleTest` is used to test a single module in isolation.

**Data boundaries are kept by convention.** Spring Modulith only sees Java code, not SQL, so it can't stop one module from querying another's tables. Each module owns its tables, marked by a prefix such as `inv_` or `ord_`, and its own Flyway migrations. There are no joins or foreign keys across modules; modules refer to each other's data by ID only. If the convention turns out not to hold, the next step is a separate PostgreSQL schema and database role per module.

**Modules integrate through events.** Changes that other modules care about are published as Spring Modulith events. When a module is extracted, those same events are sent to Kafka with `@Externalized`, with little change on the publishing side. Spring Modulith's event publication registry stores each event in the same transaction as the change that caused it, so an event is never lost if the application crashes right after committing.

A module stays in the monolith until there is a concrete reason to extract it:

- **Its scaling needs are very different from the rest.** For example, check-in traffic is near zero for weeks and then spikes on the day of an event.
- **It needs its own release cycle.**
- **Its failures need to be isolated.** An unstable module shouldn't be able to take checkout down with it.

## Alternatives Considered

### Alternative 1: Microservices from the start
Separate services would give independent deployment and scaling. But they bring networking between services, distributed transactions, service discovery and orchestration on day one, before anyone knows whether the boundaries are right. Moving a wrong boundary inside a monolith is a refactor; moving it between services is a migration.

### Alternative 2: A plain layered monolith
Organizing the code by technical layer, such as controllers, services and repositories, is the simplest option. But it spreads every feature across all layers and draws no line between business areas, so coupling grows unchecked and extracting anything later becomes a rewrite.

## Consequences

### Positive
There is one application to build, deploy, run locally and observe.

Work inside a single module stays in one ACID transaction. Work that spans modules goes through events, so it is eventually consistent, and that is stated wherever it matters.

The build catches illegal dependencies between modules before they become habits.

Extracting a module mostly means moving its events to Kafka and its tables to a new database, not rewriting its logic.

### Negative
**Modules can't be deployed or scaled on their own until they are extracted.** *Mitigation:* the whole application runs as several replicas behind the ingress.

**A crash or memory leak in one module affects all of them.** *Mitigation:* several replicas mean one failing instance doesn't take the system down, and per-module metrics show where a problem started.

**All modules share one database connection pool.** A slow dashboard query could take connections that checkout needs during a sale. *Mitigation:* heavy read work runs off read models built from events, and pool usage is monitored.

**Extraction is still real work.** A module moving out needs its own pipeline, deployment and network communication.
