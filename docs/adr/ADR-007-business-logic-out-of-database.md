# ADR-007: Business Logic Stays Out of the Database

## Status
Accepted. Amended 2026-12-20: round trips measured (see [Amendments](#amendments)).

## Context
Some rules already live in storage on purpose: ADR-003 relies on a partial unique index to make oversells impossible, and ADR-004 uses Lua scripts in Redis to claim holds atomically. Without a clear line, that can spread into stored procedures, triggers and views that hold real business logic.

Logic inside the database is invisible to the tools the rest of the design depends on:

- **Module boundaries.** Spring Modulith (ADR-001) checks Java code only. A trigger or procedure could touch another module's tables without failing the build.
- **Observability.** A trigger doesn't show up in a trace; Tempo would show a fast `UPDATE` and hide what it set off. A Micrometer timer can wrap a Java method, not a trigger (NFR-5).
- **Testing.** Rules in Java can be unit tested in milliseconds; rules in the database need a running database (NFR-7).
- **The locking comparison.** Switching between FR-3's two strategies should be a code change, not a change to objects deployed in the database.

## Decision
**Invariants go in constraints; logic goes in code.**

The difference: an invariant has to be true forever for the data to make sense, while a rule can change because someone decides it should. "A price is greater than zero" and "a seat has at most one active owner" are invariants. "A user can hold at most four seats" is a rule; tomorrow it could be six.

The database enforces invariants only: primary keys, unique and partial unique indexes, foreign keys within a module, `NOT NULL`, defaults, and `CHECK` constraints that pass the test above. A `CHECK` constraint that encodes a changeable rule isn't allowed.

Everything else stays in Java: whether a sale can happen, order state transitions, pricing, limits, refunds and waitlist promotion.

That means no stored procedures, triggers, database functions, views or materialized views. Flyway migrations (NFR-9) contain only tables, indexes and constraints. Read models such as the organizer dashboard (FR-12) are built by Kafka consumers from events (ADR-005). `created_at` and `updated_at` come from Spring Data JPA auditing, not triggers.

A single SQL statement that makes an operation atomic, such as a conditional `UPDATE ... WHERE status = 'AVAILABLE'`, is fine. It's a query that lives and is versioned in the Java code, not logic stored in the database.

The Redis Lua scripts from ADR-004 are the one exception, and they follow the same rule: they only do atomic checks and writes, and every business value, such as the per-user limit and hold lifetime, is passed in from Java.

A CI check fails the build if a Flyway migration contains `CREATE FUNCTION`, `CREATE PROCEDURE`, `CREATE TRIGGER`, `CREATE VIEW` or `CREATE MATERIALIZED VIEW`.

## Alternatives Considered

### Alternative 1: A stored procedure for checkout
The strongest alternative. One procedure could confirm a sale in a single round trip, so row locks would be held for less time under contention. But it would bury the core of FR-3 in the database, make switching locking strategies a database deployment, and be invisible to Modulith's checks and to tracing.

### Alternative 2: Triggers for state changes, audit rows and timestamps
Convenient, but triggers run logic the application can't see. They don't appear in traces or metrics, can cross module boundaries unnoticed, and make it hard to predict what a simple `UPDATE` really does. The audit history the system needs is kept explicitly in `inv_seat_allocations` (ADR-003).

### Alternative 3: Materialized views for the dashboard
A materialized view could compute dashboard figures inside PostgreSQL, but it is business logic in SQL, invisible to Modulith and tracing, and refreshing it would add load to the database that is already the contention point. ADR-005 builds read models from events instead.

### Alternative 4: No constraints at all
A purely passive database would make every guarantee depend on the application being bug-free. The partial unique index in ADR-003 exists precisely so that a locking bug can't cause an oversell.

## Consequences

### Positive
Every business rule is visible to Spring Modulith, to traces and metrics, and to unit tests, and it is written in one language.

Switching locking strategies or extracting a module never means changing objects deployed in the database.

Invariants still hold when the application code is wrong.

### Negative
**More round trips per checkout.** Each step of a sale is a separate statement from Java, so row locks are held across several network round trips that a stored procedure would avoid. *Mitigation:* checkout transactions are short and contain no external calls (ADR-003), and the benchmark measures how long locks are held. If round trips turn out to dominate, a single narrowly scoped function for the seat transition can be reconsidered in a new ADR. *(Amended 2026-12-20: measured; see [Amendments](#amendments).)*

**Applying the invariant test still takes judgement.** *Mitigation:* the CI check catches procedures, functions, triggers and views, and migrations are reviewed against the test.

## Amendments

### 2026-12-20: Round trips measured

The benchmark confirmed this risk. The pessimistic checkout held its row lock across four round trips: the locking `SELECT`, the `UPDATE`, the `INSERT` and `COMMIT`. The conditional strategy (ADR-003) does the seat transition in one statement written in the Java code, which this ADR already allows, so a checkout now holds the lock across two: that statement and `COMMIT`. Connection hold time dropped 14% ([results](../../k6/results/2026-12-19-azure-sale-latency-1000.md)). No database function was needed.

