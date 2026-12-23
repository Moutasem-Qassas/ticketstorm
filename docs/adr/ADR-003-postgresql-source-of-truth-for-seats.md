# ADR-003: PostgreSQL as the Source of Truth for Seat State

## Status
Accepted. Amended 2026-12-20: benchmark result and default strategy (see [Amendments](#amendments)).

## Context
Only one store can decide who owns a seat. Everything else that knows about seat state, such as the cache, Redis holds and read models, may be stale.

The system must never assign one seat to two orders (NFR-1), and that requirement outranks every latency target.

A confirmed sale must survive a crash. Losing that write isn't a cache miss; it means a seat sold twice, or money taken with no ticket.

Seat data is relational: an event has a seat map, the map has seats, and a sold seat is linked to an order and a ticket. These have to change together in one transaction.

FR-3 compares two locking strategies on the same data, so the store needs both row-level locks and version-based optimistic concurrency.

The buyer waits for the checkout response and must know, when it returns, whether the seat is theirs. The sale can't be decided by a background job that the client polls.

A hold lasts a few minutes (FR-2), but ownership lasts until a refund (FR-11), and a refund must keep the record of the original sale.

ADR-001 rules out foreign keys and joins across modules, so the one-owner-per-seat guarantee has to live inside a single module.

## Decision
PostgreSQL decides who owns a seat. Every sale is confirmed in a PostgreSQL transaction, through JPA.

Redis holds (ADR-004) keep most buyers away from a seat while someone else is checking out, but **a hold is never proof of ownership**. Checkout always re-checks the seat in PostgreSQL, so if Redis loses or expires a hold, the worst outcome is a failed checkout, never an oversell.

The `inventory` module owns two tables:

- **`inv_seats`** has one row per seat, with a `status` (`AVAILABLE` or `SOLD`) and a `version` column. This is the row competing buyers fight over, and where both FR-3 strategies apply:
  - pessimistic: `@Lock(PESSIMISTIC_WRITE)`, which issues `SELECT ... FOR UPDATE` before the status is checked and changed;
  - optimistic: `@Version`, so a concurrent update fails with a version conflict and checkout retries.
- **`inv_seat_allocations`** records every sale. `order_id` is a plain ID with no foreign key, following ADR-001.

A sale sets the seat to `SOLD` and inserts an allocation in the same transaction. Underneath both locking strategies, a partial unique index makes a second active sale impossible:

```sql
CREATE UNIQUE INDEX uq_inv_seat_allocations_active
    ON inv_seat_allocations (event_id, seat_id)
    WHERE status = 'SOLD';
```

A seat can have any number of `REFUNDED` or `REVERSED` allocations but only one `SOLD` one, which allows resale while still rejecting a double sale if the locking code is ever wrong. Both tables live in `inventory`, so the guarantee still holds after `ordering` is extracted.

When the index rejects an insert, Spring raises a `DataIntegrityViolationException`. Checkout catches it and returns the same "seat no longer available" response as a lost lock race, rather than a 500.

Allocations are never deleted. A refund sets the allocation to `REFUNDED`, and a sale reversed because its payment couldn't be captured (ADR-005) sets it to `REVERSED`; either way, the seat goes back to `AVAILABLE` in the same transaction.

A `sold_to_order_id` column on the seat row would have been simpler, but clearing it on refund would erase who owned the seat before. With refunds in scope, the separate allocation table is worth the extra insert per sale.

## Alternatives Considered

### Alternative 1: Redis as the source of truth
Redis is fast, and a Lua script can check and claim a seat atomically. It even supports optimistic check-and-set with `WATCH` and `MULTI`.

But it can lose confirmed sales. The default RDB snapshots can lose minutes of writes in a crash, AOF with `everysec` can lose about a second, and replication is asynchronous, so a failover can drop writes that were already acknowledged. A distributed lock such as Redlock doesn't help: the lock is advisory, it has known safety problems with clock drift and process pauses, and the ownership record still lives in a store that can lose it. Redis also has no row-level locking for the pessimistic half of FR-3, and no relational integrity.

### Alternative 2: A Kafka log as the source of truth
Sending every claim for an event through one partition would serialize claims, making oversells impossible without any locking.

But a claim in a log is asynchronous: the buyer would submit and then poll for the result. Current seat state would come from a projection that lags behind, so a buyer could see a seat as free after it was taken. Partitioning has no good answer either. Partitioning by event puts the biggest sale on a single consumer, exactly where throughput matters most. Partitioning by seat spreads a four-seat order across partitions, so it can no longer be claimed atomically. Kafka's actual role is described in ADR-005.

### Alternative 3: A document store such as MongoDB
MongoDB has single-document atomicity, partial unique indexes and optimistic locking through Spring Data's `@Version`.

The trouble is modeling. One document per event makes each sale atomic but puts every buyer on the same document. One document per seat removes that contention but turns every multi-seat order into a multi-document transaction, which MongoDB treats as the exception, not the normal path. There is no equivalent of `SELECT ... FOR UPDATE` for FR-3's pessimistic strategy, and the links between events, seats, orders and tickets would be maintained by hand.

PostgreSQL is the only option that covers everything above: durable commits (with `synchronous_commit` left at its default of `on`), related data changing in one transaction, both locking strategies, an answer within the request, and the one-owner rule enforced by the schema itself.

## Consequences

### Positive
Correctness doesn't depend on the application code being right. If a lock is misused, a retry misbehaves or a refactor breaks an assumption, the index still rejects the second sale.

Both locking strategies run on the same tables and the same transactions, so the benchmark compares the strategies, not two different storage engines.

The full sale history stays in `inv_seat_allocations`, so refunds and disputes can always answer who owned a seat and when.

### Negative
**PostgreSQL is the contention point and the throughput ceiling for checkout.** *Mitigation:* Redis holds (ADR-004) keep most competing buyers away before they reach the database.

**Every checkout holds a pooled connection for the length of its transaction,** which adds to the connection pool pressure described in ADR-002. *Mitigation:* checkout transactions are short and never contain external calls; the pool is sized from benchmark results.

**Lock contention costs latency.** With pessimistic locking, buyers for the same seat wait on each other; with optimistic locking, they retry, and unbounded retries under a spike would become a retry storm against the same row. *Mitigation:* optimistic retries are capped at a small number with jittered backoff, after which checkout returns "seat no longer available". The benchmark measures both strategies and decides the default. *(Amended 2026-12-20: decided; see [Amendments](#amendments).)*

**A popular seat is a hot row.** Buyers for the same seat queue on one row by design. That is correct behavior, but it limits how fast a single contested seat can be resolved. If one PostgreSQL instance ever becomes the limit, seat state can be partitioned by event; that isn't built.

## Amendments

### 2026-12-20: Benchmark result and default strategy

#### Context
The consequences above leave the default strategy to the benchmark. On Azure, with 1,000 buyers released at once on 500 seats, pessimistic and optimistic locking performed the same within run-to-run noise: sale p95 medians of 856 and 777 ms with overlapping ranges, and no lock waits recorded ([data](../../k6/results/2026-12-16-azure-locking-1000.csv)). The Redis holds (ADR-004) already keep buyers off each other's seats, so the two strategies almost never compete for the same row. What decided sale latency was how long each sale held its row lock and its pool connection: about 16 ms with the pessimistic strategy, across four round trips with entity loading in between.

#### Decision
A third strategy, `conditional`, sells seats with one statement: it locks the requested seats in seat order, updates only the ones still `AVAILABLE`, and inserts their allocations, returning what it sold. If it sold fewer seats than requested, the transaction rolls back. It is the default; `pessimistic` and `optimistic` stay available behind the same flag.

Every strategy now waits at most 3 s for a row lock, set once per connection (`lock_timeout`) instead of as a hint on one query. This also bounds the optimistic strategy's wait at flush time, which had no limit before.

#### Results
Interleaved A/B on the same VMs ([results](../../k6/results/2026-12-19-azure-sale-latency-1000.md)): connection hold time 15.6 → 13.4 ms, sale p95 687 → 558 ms, throughput +11%, zero oversells.

#### Consequences
- **Positive:** the row lock is held for two round trips instead of four, and Hibernate is out of the sale path.
- **Negative:** the rule that only an available seat can be sold now lives in two places, `InventorySeat.sell()` and the statement. *Mitigation:* the full integration suite, including the concurrent race test, runs against all three strategies, and the partial unique index still rejects a double sale.

