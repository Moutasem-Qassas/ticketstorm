# Exploratory: database connection pool size under a 1,000-buyer spike (laptop)

Date: 2026-12-15

> **Exploratory run, not a published result.** k6 and the application shared one laptop, so run-to-run latency noise is around 30%. Counts are reliable; latency is only good for a rough comparison.

## Question

In [the previous run](2026-12-15-laptop-sold-marker-1000.md), about 490 legitimate sales arrived within a second and queued for 10 HikariCP connections. Does a bigger pool shorten that queue, or does PostgreSQL, with 4 CPUs, just move the waiting inside the database?

One variable changes: the HikariCP maximum pool size (10, 20, 40). All three series ran in the same session, one after another.

## Setup

| | |
|---|---|
| Machine | Intel Core i7-1165G7 (4 cores / 8 threads), 8 GB RAM, Windows with WSL 2 |
| Docker VM | 4 vCPUs, 3.8 GB memory |
| Running | `app`, `postgres`, `redis-holds`, `k6` (same machine) |
| Code | commit `82c9f0f` (sold-seat marker included) |
| Data | 1 event, 500 seats |
| Load | 1,000 buyers released at once, up to 3 seat attempts each |
| Locking | pessimistic |
| Pool size | 10, 20, 40 (confirmed from `hikaricp_connections_max` before each series) |
| Procedure | Cold start, 3 discarded warm-up runs, 5 measured runs, 60 s cooldown |
| Conditions | Keycloak, Kafka, Mailpit and the cache Redis stopped
## Correctness

0 oversold seats in all 24 runs, warm-ups included. Sold seats = sold allocations = k6 confirmed sales in every run, and no sale attempt was for an already-sold seat.

## Results (measured runs)

Sale p95:

| Run | Pool 10 | Pool 20 | Pool 40 |
|---|---|---|---|
| 1 | 1.39 s | 1.81 s | 1.45 s |
| 2 | 1.08 s | 1.75 s | 1.50 s |
| 3 | 935 ms | 1.07 s | 1.39 s |
| 4 | 1.16 s | 1.19 s | 1.36 s |
| 5 | 729 ms | 1.06 s | 1.40 s |
| **Median** | **1.08 s** | **1.19 s** | **1.40 s** |
| Range | 729 ms–1.39 s | 1.06–1.81 s | 1.36–1.50 s |

Hold p95 and throughput:

| | Pool 10 | Pool 20 | Pool 40 |
|---|---|---|---|
| Hold p95 median | 410 ms | 738 ms | 650 ms |
| Requests/s median | 1,539 | 1,371 | 1,323 |

## What the numbers show

**A bigger pool did not help, and every indicator moved the wrong way.** Sale p95 median rose from 1.08 s (pool 10) to 1.19 s (pool 20) and 1.40 s (pool 40), and throughput fell from about 1,540 to 1,320 requests per second. All five pool-40 runs were slower than the pool-10 median. Each step on its own is within this machine's noise, but sale latency, hold latency and throughput all point the same way.

**The hold endpoint got slower too, although it never touches PostgreSQL.** That points to CPU contention: with more connections, more database work runs at once, more application threads are busy, and the same 4 CPUs serve everything, including holds.

This matches how connection pools behave on small machines. With 4 CPUs, PostgreSQL can only run a few queries truly in parallel. Extra connections don't add capacity; they move the queue from the application's pool into the database and add switching and locking overhead.

**Pool 10 stays the default.** Its size is close to the usual starting point for 4 cores, and nothing here argues for more.

## Limitations

- k6 and the application share the same machine and compete for CPU.
- The differences between consecutive pool sizes are each within the laptop's noise; the conclusion rests on the consistent direction across three indicators.
- The pool size that is right for a different machine has to be measured on that machine.
