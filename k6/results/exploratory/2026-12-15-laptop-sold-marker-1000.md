# Exploratory: effect of the Redis sold-seat marker under a 1,000-buyer spike (laptop)

Date: 2026-12-15

> **Exploratory run, not a published result.** k6 and the application shared one laptop, so run-to-run latency noise is around 30%. Counts are reliable; latency is only good for a rough comparison.

## What changed since the previous run

One change: the Redis sold-seat marker (ADR-004 amendment, 2026-12-11). After a sale commits, its seats are added to `sold-seats:{eventId}`, and claims on sold seats are rejected in Redis. Everything else is identical to [the previous run](2026-12-10-laptop-locking-1000.md): same machine, data, load, configuration and procedure.

## Setup

| | |
|---|---|
| Machine | Intel Core i7-1165G7 (4 cores / 8 threads), 8 GB RAM, Windows with WSL 2 |
| Docker VM | 4 vCPUs, 3.8 GB memory |
| Running | `app`, `postgres`, `redis-holds`, `k6` (same machine) |
| Data | 1 event, 500 seats |
| Load | 1,000 buyers released at once, up to 3 seat attempts each |
| App defaults | HikariCP pool of 10 connections, virtual threads on, hold TTL 5 min, sold-set TTL 24 h |
| Procedure | Cold start, 3 discarded warm-up runs, 5 measured runs, 60 s cooldown |
| Conditions | Keycloak, Kafka, Mailpit and the cache Redis stopped
## Correctness

| | Pessimistic | Optimistic |
|---|---|---|
| Oversold seats (all 16 runs, incl. warm-ups) | 0 | 0 |
| Sold seats = sold allocations = k6 confirmed sales | yes, every run | yes, every run |

## Wasted sale attempts

A wasted attempt is a buyer who got a hold and then a `409` at checkout because the seat was already sold (`sales_rejected`).

| | Before (2026-12-10) | After |
|---|---|---|
| Pessimistic, per measured run | 20–388 | **0** |
| Optimistic, per measured run | 23–55 | **0** |
| Holds claimed vs sales confirmed | up to 878 holds for ~490 sales | equal in every run |

In all 16 runs of this series, including warm-ups, every hold that was granted turned into a sale. Buyers who chose a sold seat were rejected at the claim step in Redis instead of at checkout in PostgreSQL.

## Latency (p95, measured runs)

| Run | Pessimistic hold | Pessimistic sale | Optimistic hold | Optimistic sale |
|---|---|---|---|---|
| 1 | 456 ms | 1.35 s | 364 ms | 1.05 s |
| 2 | 299 ms | 945 ms | 387 ms | 986 ms |
| 3 | 299 ms | 806 ms | 356 ms | 993 ms |
| 4 | 412 ms | 1.04 s | 1.10 s | 1.91 s |
| 5 | 384 ms | 1.03 s | 554 ms | 1.11 s |
| **Median** | **384 ms** | **1.03 s** | **387 ms** | **1.05 s** |
| Range | 299–456 ms | 806 ms–1.35 s | 356 ms–1.10 s | 986 ms–1.91 s |
| Previous median | 388 ms | 1.11 s | 512 ms | 1.05 s |

## What the numbers show

**The marker removed all wasted checkout work.** `sales_rejected` dropped from up to 388 per run to 0 in every run, and the number of holds granted now equals the number of sales. Requests that cannot succeed no longer take a database connection.

**Latency did not change measurably.** Sale p95 medians moved from 1.11 s to 1.03 s (pessimistic) and stayed at 1.05 s (optimistic), well inside the noise on this machine. About 490 legitimate sales still arrive within a second and queue for 10 database connections, so the pool remains the bottleneck for sale latency.

**Pessimistic and optimistic still perform the same**, as in the previous run.

## Limitations

- k6 and the application share the same machine and compete for CPU.
- Optimistic run 4 is an outlier on both endpoints (hold 1.10 s, sale 1.91 s), consistent with laptop noise rather than the strategy.
- Each buyer picks random seats, so the number of sold seats varies between 490 and 497 per run.
