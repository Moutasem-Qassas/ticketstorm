# Exploratory: locking strategies under a 1,000-buyer spike (laptop)

Date: 2026-12-10

> **Exploratory run, not a published result.** k6 and the application shared one laptop, so run-to-run noise is around 30%. Counts (oversells, wasted sales) and the observed bottleneck are reliable; the latency figures are only good for a rough comparison between the two strategies.

## Setup

| | |
|---|---|
| Machine | Intel Core i7-1165G7 (4 cores / 8 threads), 8 GB RAM, Windows with WSL 2 |
| Docker VM | 4 vCPUs, 3.8 GB memory |
| Running | `app`, `postgres`, `redis-holds`, `k6` (same machine) |
| Data | 1 event, 500 seats |
| Load | 1,000 buyers released at once, up to 3 seat attempts each |
| App defaults | HikariCP pool of 10 connections, virtual threads on, hold TTL 5 min |
| Procedure | Cold start, 3 discarded warm-up runs, 5 measured runs, 60 s cooldown |
| Conditions | Keycloak, Kafka, Mailpit and the cache Redis stopped |

## Correctness

| | Pessimistic | Optimistic |
|---|---|---|
| Oversold seats (all runs, incl. warm-ups) | 0 | 0 |
| Sold seats = sold allocations = k6 confirmed sales | yes, every run | yes, every run |

## Latency (p95, measured runs)

| Run | Pessimistic hold | Pessimistic sale | Optimistic hold | Optimistic sale |
|---|---|---|---|---|
| 1 | 388 ms | 1.11 s | 571 ms | 1.28 s |
| 2 | 422 ms | 1.25 s | 521 ms | 1.17 s |
| 3 | 458 ms | 1.26 s | 512 ms | 1.05 s |
| 4 | 309 ms | 837 ms | 349 ms | 952 ms |
| 5 | 243 ms | 727 ms | 341 ms | 909 ms |
| **Median** | **388 ms** | **1.11 s** | **512 ms** | **1.05 s** |
| Range | 243–458 ms | 727 ms–1.26 s | 341–571 ms | 909 ms–1.28 s |

## What the numbers show

**No measurable difference between the strategies at this load.** Sale p95 medians are 1.11 s (pessimistic) and 1.05 s (optimistic), and the ranges overlap almost completely.

The hold endpoint works as a control: it runs the same code in both modes and never touches PostgreSQL, yet its median differs by about 30% between the two series. That is the noise floor on this machine, and the 6% difference in sale latency is well inside it.

This is expected with Redis holds in front of checkout. Holds keep buyers apart, so almost no two transactions compete for the same seat row: the pessimistic lock rarely waits and the optimistic version check rarely fails. Both strategies end up doing the same work.

**The bottleneck is the connection pool and CPU, not locking.** During runs, all 10 HikariCP connections were busy with several hundred sale requests waiting for one, and the app container used most of the 4 available CPUs. Sale p95 misses the 500 ms target for that reason. Hold p95 meets it in most measured runs.

**Wasted sale attempts.** Between 20 and 388 sales per run (`sales_rejected`) were for seats that had already been sold: after a sale the hold key is released, so the seat looks free in Redis again, the next buyer holds it, and only the sale finds out in PostgreSQL. Each of those attempts still takes a database connection.

## Limitations

- k6 and the application share the same machine and compete for CPU.
- Each buyer picks random seats, so the number of sold seats varies between 490 and 498 per run.
