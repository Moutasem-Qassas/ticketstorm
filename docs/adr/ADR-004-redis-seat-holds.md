# ADR-004: Redis for Seat Holds

## Status
Accepted. Amended 2026-12-11: sold seat marker (see [Amendments](#amendments)).

## Context
ADR-003 makes PostgreSQL the only authority on seat ownership and treats holds as advisory. This ADR decides where holds live and how they behave.

Holds exist to reduce contention, not to guarantee correctness. Without them, every buyer who clicks a seat would go straight to the seat rows in PostgreSQL. A hold keeps others away from a seat while one buyer checks out.

What holds need:

- **Atomic claims.** When several buyers pick the same seat at the same moment, exactly one gets it, and the others hear immediately that it's taken.
- **All or nothing.** A buyer picking four seats holds all four or none, so a partial hold never blocks seats the buyer can't use.
- **Expiry on their own.** A hold lasts five minutes by default (FR-2) and must release without cleanup. It can be extended once when payment starts, so a buyer who is paying doesn't lose the seat (FR-4).
- **Reliable expiry signals.** When a hold on a sold-out event expires, the next buyer on the waitlist is promoted (FR-7), so the system has to find out that a hold expired, not just stop honoring it.
- **Per-user limits.** A user can hold only a fixed number of seats per event (FR-10), which means counting a user's live holds atomically.
- **Shared across instances.** The application runs as several replicas, and all of them must see the same holds.

Holds are read and written far more often than seats are sold, so putting them in PostgreSQL would load the very resource they're meant to protect. Losing a hold is acceptable, though: since PostgreSQL decides every sale, a lost hold only causes a failed checkout, never an oversell.

## Decision
Seat holds live in Redis.

### Keys and expiry
Each held seat is a key, `hold:{eventId}:{seatId}`, holding the ID of the hold that owns it, with a TTL. An abandoned hold disappears on its own.

All keys for an event share the `{eventId}` hash tag, so they land on the same slot and the multi-key scripts below keep working if Redis ever runs as a cluster.

### Claiming a hold
A single Lua script, which Redis runs atomically:

1. checks that none of the selected seats is held;
2. checks that the user's live holds for the event, plus the new seats, stay within the limit;
3. only if both pass, writes every hold key with its TTL, adds the seats to the user's hold set, and adds their expiry times to the event's expiry index.

If any check fails, nothing is written. Two buyers can never both get the same seat, because Redis runs one script at a time.

### Extending and releasing
Extension and release are also Lua scripts, and they only act if the stored hold ID matches. A buyer whose hold already expired can't extend or delete a hold that someone else has since claimed on the same seat. Checkout extends the hold once, to a fixed maximum, when payment starts.

### Per-user limit
Each user's holds for an event are a sorted set scored by expiry time. The claim script drops expired entries before counting, so the limit only counts live holds.

### Detecting expiry
Redis keyspace notifications are fire-and-forget: if no subscriber is connected when a key expires, the notification is gone. They aren't used.

Instead, each event has an expiry index, a sorted set of held seats scored by expiry time. Every few seconds, a sweeper runs a Lua script that atomically removes and returns the entries that have expired. Because the removal is atomic, each expired hold goes to exactly one application instance, even though every instance runs the sweeper. The sweeper then publishes a `HoldExpired` event for each one, without checking anything in PostgreSQL.

The waitlist module consumes `HoldExpired`. Only events with a waitlist, which means sold-out events, lead to a database check: the waitlist confirms the seat is still free before promoting the next buyer. Every other expired hold costs no query at all.

Expiry times come from Redis server time inside the scripts, so clock drift between application instances doesn't matter.

### Checkout
Checkout requires a valid hold ID, confirms the hold in Redis, and then decides the sale in PostgreSQL (ADR-003). After the commit, it deletes the hold keys and removes the seats from the user's hold set and the expiry index. If that cleanup fails, the keys expire anyway; the sweeper publishes `HoldExpired` as usual, and the waitlist sees the seat is sold and promotes no one. *(Amended 2026-12-11: after the commit, checkout converts the hold into sold seats instead of deleting it; see [Amendments](#amendments).)*

### Deployment
Holds run on their own Redis instance, separate from the catalog cache. The cache uses `allkeys-lru`, which is right for a cache but would quietly delete live holds and per-user counts under memory pressure. The holds instance uses `noeviction`. Eviction policy is set per instance, not per database, so the two can't share one. Rate-limit buckets (FR-10) live on the holds instance for the same reason.

Holds need no persistence: losing them on a restart only causes failed checkouts.

### When Redis is down
Hold requests fail fast with `503` and checkout doesn't start. Sales would still be correct without holds, since PostgreSQL decides them, but the database would lose its protection exactly when traffic peaks. Failing closed keeps a Redis outage from becoming a PostgreSQL overload.

## Alternatives Considered

### Alternative 1: Holds as PostgreSQL rows
A holds table with an `expires_at` column would make claims transactional and all-or-nothing for free. But it puts the busiest traffic in the system onto the database and connection pool that holds exist to protect, pays for durability holds don't need, and still needs a cleanup job, because PostgreSQL has no TTL.

### Alternative 2: PostgreSQL advisory locks
`pg_try_advisory_lock` claims a seat without writing a row. But a session-level advisory lock is tied to a connection, so every hold would keep a pooled connection busy for five minutes; a few hundred holds would exhaust the pool. A transaction-level lock is released at commit, so it can't last from seat selection to payment. Neither kind expires on its own.

### Alternative 3: In-memory holds in each instance
A local cache such as Caffeine would be the fastest, with no network call. But each replica would only see its own holds, so two buyers on different instances could hold the same seat.

### Alternative 4: Keyspace notifications for expiry
Redis can publish an event when a key expires, which would remove the need for a sweeper. But if no subscriber happens to be connected, during a deployment for example, the notification is lost and the waitlisted buyer is never promoted.

## Consequences

### Positive
PostgreSQL mostly sees buyers who already hold their seats, so contention on a seat row drops from thousands of buyers to about one.

Multi-seat holds are all or nothing, and the per-user limit is checked in the same atomic step, so a bot can't grab more seats than allowed, even across instances.

Waitlist promotion doesn't depend on a subscriber being connected, so no expired hold is missed.

### Negative
**Lua scripts are logic outside Java.** They are harder to read, test and debug, and they sit close to the line drawn in ADR-007. *Mitigation:* scripts only do atomic checks and writes; rules such as the per-user limit and hold lifetime are passed in from Java. The scripts are versioned in the repository and tested against a real Redis in Testcontainers.

**A Redis outage stops new checkouts,** because holds fail closed. *Mitigation:* Redis health is monitored and alerted on. If availability ever matters more than protecting PostgreSQL, this can be revisited.

**Another Redis instance to run.** *Mitigation:* both instances use the same image with different configuration.

**Expiry is noticed a few seconds late,** because the sweeper runs on an interval. A few seconds of delay is fine for waitlist promotion.

**Claims for one popular event run one at a time in Redis.** *Mitigation:* the scripts touch only a handful of keys and run in microseconds; their cost is part of the benchmark.

## Amendments

### 2026-12-11: Sold seat marker

#### Context
When a sale commits, its hold keys are removed, so a sold seat looks free in Redis again. Under a flash-sale spike, new buyers claim holds on already-sold seats and only fail when checkout reaches PostgreSQL, taking a database connection for a sale that cannot succeed.

The exploratory load test measured this ([k6/results/exploratory/2026-12-10-laptop-locking-1000.md](../../k6/results/exploratory/2026-12-10-laptop-locking-1000.md)): 20–388 of each run's sale attempts (4–40%) were for seats already sold, while up to about 400 requests waited for one of 10 database connections.

#### Decision
Redis keeps a per-event set of sold seat IDs, and claims reject any seat in it.

- **Key:** `sold-seats:{eventId}`, a set of `seatId` members sharing the `{eventId}` hash tag, so it stays in the same cluster slot as the event's other hold keys.
- **Advisory only (ADR-003):** PostgreSQL remains the only authority on seat ownership. Losing the set, through a restart, expiry or a failed write, only causes a wasted checkout attempt that PostgreSQL still rejects, never an oversell.
- **Atomic confirmation at checkout:** after the sale transaction commits, one Lua script (`confirm-holds.lua`) adds every confirmed seat to `sold-seats:{eventId}`, regardless of whether its original hold still exists. It deletes the corresponding `hold:{eventId}:{seatId}` keys and removes the seats from `user-holds:{eventId}:{userId}` and `hold-expiry:{eventId}` only when the hold ID still matches. This ensures that an expired hold cannot leave a committed sale unmarked, and that confirmation never deletes another buyer's hold. The set's TTL is extended as described under Lifetime. If the script fails, PostgreSQL remains the source of truth for sold seats, while any remaining holds expire on their own.
- **Claim check:** `claim-holds.lua` checks every requested seat against `sold-seats:{eventId}` before checking active holds or writing anything. If any seat is sold, nothing is written and the claim fails with `409 Conflict` (`/problems/seat-sold`).
- **Lifetime:** the holds instance runs with `noeviction`, so the set must expire. `confirm-holds.lua` extends its TTL to at least `ticketstorm.hold.sold-ttl` (default `24h`) whenever seats are added, and never shortens it. A fixed window keeps inventory from reading the event's sale window from catalog on the hot path. If no seat is sold for longer than the window, the set expires and the system falls back to the earlier behaviour: holds on sold seats succeed again and PostgreSQL rejects the sale. That is acceptable because flash-sale traffic is bursty: most sales happen in the first minutes, when every sale refreshes the TTL.
- **Refunds and reversals:** any flow that moves a seat out of `SOLD` in PostgreSQL must remove it from `sold-seats:{eventId}` (`SREM`) after its transaction commits, on a best-effort basis. If that fails, buyers get a false `409` for the seat until the set expires. That is safe: no oversell is possible.

#### Alternatives considered
- **No TTL:** simplest, but on a `noeviction` instance one set per event would accumulate forever.
- **TTL from the event's sale window:** exact, but inventory would need event times, either by reading catalog on the hot path, which crosses the module boundary, or by adding them to `EventPublished`. Possible later if 24 hours proves too short.
- **Checking PostgreSQL at claim time:** exact, but it puts every claim back on the database that holds exist to protect.

#### Consequences
- **Positive:** holds on sold seats are rejected in Redis in microseconds, so doomed sales no longer queue for database connections.
- **Negative:** one more key with its own lifetime per event, and refunds must remember to remove seats from it. A failed `SREM` causes false `409`s until the set expires.
