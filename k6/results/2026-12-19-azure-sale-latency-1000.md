# Sale latency under a 1,000-buyer spike: locking strategy and observability (Azure)

Date: 2026-12-19

> **Result.** With the single-statement conditional sale strategy and Spring Modulith's per-module observation turned off, sale p95 is **471 ms** (median of 10 runs) on a 4-vCPU instance with 1,000 buyers released at once, under the 500 ms target (NFR-2). Hold p95 is 230 ms. **0 oversold seats in every run.** Each step was predicted before it was measured.

## Question

Earlier runs showed sale latency is set mostly by how long each sale holds its row lock and its pool connection. Two changes target that time:

1. **Conditional strategy:** sell seats with one SQL statement instead of locking, loading the entities and flushing them through Hibernate.
2. **No module observation:** turn off Spring Modulith's per-module observation, which a JFR profile showed running on every module call.

Does each change shorten the connection hold time, and does sale p95 follow?

## Setup

| | |
|---|---|
| Region | Azure, Central India |
| App VM | Standard_D4s_v4: 4 vCPUs (2 cores with hyper-threading), 16 GB, Intel Xeon Platinum 8272CL, Premium SSD, accelerated networking |
| Load VM | Standard_D2ds_v4: 2 vCPUs, 8 GB, same CPU model, same virtual network |
| OS / runtime | Ubuntu 24.04, Docker Engine with Compose; Java 21 (Temurin JRE), Spring Boot 4.1.3, PostgreSQL 18.7, Redis 8.8 |
| Running on the app VM | `app`, `postgres`, `redis-holds` only |
| Network | k6 reaches the app on its private IP; the app's ports are not exposed to the internet |
| Data | 1 event, 500 seats |
| Load | k6 2.4.0, 1,000 buyers released at once, up to 3 seat attempts each (about 2,580 requests per run) |
| Pool | HikariCP maximum pool size 10 (confirmed from `hikaricp_connections_max` before every series) |
| Lock timeout | 3 s, set per connection |

## Code

| Series | Commit |
|---|---|
| Pessimistic vs conditional, and the JFR profile | `acc3f6c` (#35) |
| Conditional, observation on vs off | `3dbf9ba` (#37) |

## Data

Every measured run is in [2026-12-19-azure-sale-latency-1000.csv](2026-12-19-azure-sale-latency-1000.csv): one row per run, with its commit, latencies, throughput, sales, oversold seats and connection hold time. The tables below are medians of those rows.

## Method

- **Interleaved A/B.** Each comparison ran as four series in the order A, B, A, B on the same VMs in one session, so slow drift in the environment affects both sides equally. Each side gets 10 measured runs.
- **Warm-up.** Every series starts with a freshly started application, then 15 warm-up runs 5 s apart, which are discarded. In a first cloud session (2026-12-16, same VM sizes, pessimistic, commit `f43f7de`), 12 measured runs with no warm-up showed latency still improving after 10 runs ([data](2026-12-16-azure-warmup-curve-1000.csv)):

  | Run | 1 | 2 | 3 | 4 | 6 | 8 | 10 | 11 | 12 |
  |---|---|---|---|---|---|---|---|---|---|
  | Sale p95 (ms) | 3,150 | 2,190 | 1,720 | 1,560 | 1,310 | 1,190 | 1,100 | 890 | 907 |
  | Requests/s | 430 | 805 | 960 | 1,110 | 1,278 | 1,370 | 1,430 | 1,625 | 1,655 |
- **Measured runs.** 5 per series, each after a 60 s pause.
- **Every run:** seats, allocations and holds are reset before; after the run, `sql/verify.sql` checks for oversold seats. The runner stops the series on any oversold seat, on a run with no confirmed sales, or on any unexpected response.
- **Settings checked before measuring:** the runner reads the pool size and the locking mode from the running application and stops if they differ from the requested ones.
- **Monitors during every run:** CPU per second on both VMs (including steal), CPU and memory per container, PostgreSQL sessions (active, waiting on a lock, idle in transaction), HikariCP (active, pending, wait time, connection hold time), JVM CPU, JIT compilation time and GC, and PostgreSQL and Redis counters before and after.
- **Observation off** means `MANAGEMENT_TRACING_ENABLED=false`, which turns off Spring Modulith's per-module observation. HTTP, HikariCP and JVM metrics stay on. A check after traffic (2026-12-16) confirmed the switch: 0 Modulith metric lines with it off, 38 with it on.
- **Only compare within one session.** The same pessimistic configuration measured 761–855 ms sale p95 on 2026-12-16 and 687 ms here: the VMs landed on different physical hosts. Numbers from different sessions are not compared in this document.

## Correctness

**0 oversold seats in all 40 measured runs** and in every warm-up. Sold seats equalled sold allocations in every run. No lock waits, deadlocks or disk reads were recorded.

## Results

Median of 10 measured runs (range in brackets):

| | Pessimistic | Conditional | Conditional, observation off |
|---|---|---|---|
| **Sale p95** | 687 ms (543–903) | 558 ms (443–639) | **471 ms (398–528)** |
| Sale p99 | 789 ms | 628 ms | 485 ms |
| Sale runs under 500 ms | 0 of 10 | 3 of 10 | **8 of 10** |
| Hold p95 | 305 ms | 276 ms | 230 ms |
| Requests/s | 2,119 | 2,346 | 2,754 |
| Connection hold time | 15.6 ms | 13.4 ms | 10.7 ms |

The conditional strategy appears twice: in the first A/B and as the "observation on" side of the second. The two pairs of series ran independently and both give 558 ms.

### Experiment 1: pessimistic vs conditional

Sale p95 per run:

| Series | Run 1 | Run 2 | Run 3 | Run 4 | Run 5 |
|---|---|---|---|---|---|
| Pessimistic, 1st | 903 | 698 | 563 | 676 | 631 |
| Conditional, 1st | 633 | 566 | 478 | 551 | 639 |
| Pessimistic, 2nd | 670 | 543 | 707 | 805 | 775 |
| Conditional, 2nd | 547 | 612 | 498 | 443 | 575 |

(ms)

**The conditional strategy holds each connection for less time, and the ranges don't overlap:** 11.1–14.6 ms against 14.6–19.0 ms. Sale p95 falls 19% and throughput rises 11%. The queue for connections mostly disappears: HikariCP's pending count peaked at 100–280 in several pessimistic runs and stayed at 0 in 8 of 10 conditional runs.

A successful pessimistic sale makes four round trips to PostgreSQL while it holds the row lock: the locking `SELECT`, then Hibernate's flush of the `UPDATE` and the `INSERT` (two batches, one per statement), then `COMMIT`, with entity loading and dirty checking in between. The conditional sale makes two: one statement that locks the seats in order, updates the available ones and inserts the allocations, then `COMMIT`. `SaleConfirmed` is published inside the transaction but has no listener yet, so Spring Modulith stores no publication for it: a sale writes no outbox row.

### Experiment 2: conditional, observation on vs off

Sale p95 per run:

| Series | Run 1 | Run 2 | Run 3 | Run 4 | Run 5 |
|---|---|---|---|---|---|
| On, 1st | 521 | 592 | 641 | 605 | 492 |
| Off, 1st | 454 | 465 | 398 | 478 | 443 |
| On, 2nd | 569 | 548 | 568 | 480 | 365 |
| Off, 2nd | 482 | 516 | 528 | 464 | 477 |

(ms)

Turning off module observation shortens the connection hold time by 13% (12.3 → 10.7 ms) and sale p95 by 16%. Part of that observation code ran inside the sale transaction, so it lengthened the time the row lock was held, not only the CPU load.

## The model

Sales arrive almost together and are served by 10 connections, so the last sale waits for roughly:

> **sales × connection hold time ÷ pool size**

| | Model | Measured sale p95 | Measured ÷ model |
|---|---|---|---|
| Pessimistic | 490 × 15.6 ms ÷ 10 = 764 ms | 687 ms | 0.90 |
| Conditional | 490 × 13.4 ms ÷ 10 = 657 ms | 558 ms | 0.85 |
| Conditional, observation on | 490 × 12.3 ms ÷ 10 = 603 ms | 558 ms | 0.93 |
| Conditional, observation off | 490 × 10.7 ms ÷ 10 = 522 ms | 471 ms | 0.90 |

The model overestimates by 7–15% because sales don't all arrive at the same instant; they follow their holds over about a second. It was used to choose the changes and to predict them before each run:

| Change | Predicted | Measured |
|---|---|---|
| Conditional strategy | hold time about 10 ms | 13.4 ms |
| Observation off | hold time 11.7 ms, sale p95 about 490 ms | 10.7 ms, 471 ms |

The first prediction had the right direction but was optimistic: the Java code that runs while the connection is held (transaction handling and, at that point, Spring Modulith's module observation, on a busy CPU) was a bigger share than expected. Turning the observation off brought the hold time to 10.7 ms.

## Where the CPU goes

JFR profiles of the application during the spike (share of sampled CPU):

| | Pessimistic (2026-12-16) | Conditional (this session) |
|---|---|---|
| Hibernate / JPA | 18.0% | 1.4% |
| Tomcat | 16.3% | 21.5% |
| Micrometer observations | 9.6% | 12.2% |
| Spring MVC | 6.6% | 8.6% |
| Jackson | 5.3% | 7.8% |
| Application code | 2.9% | 4.7% |

With Hibernate out of the sale path, Spring Modulith's module observation is the largest single cost that isn't core HTTP handling, at about 14% of CPU in total: on every call into a module it looks up the module of the target class and reads `spring.application.name` from the environment again. The profile also showed every Redis script call checking the Lua file's modification time on the classpath; #37 loads the scripts once at startup. No virtual thread was pinned in either profile.

## Environment checks

- **CPU steal: 0** on both VMs in every sample.
- **k6 is not distorting the latency:** `http_req_waiting` p95 is within 1.4 ms of `http_req_duration` p95 in every run, so the time is spent on the server.
- **The load VM** reached at most 85% CPU for about one second at the start of each spike.
- **PostgreSQL:** no lock waits, no deadlocks and no disk reads (everything served from memory).

## Decisions

- Make the conditional strategy the default; pessimistic and optimistic stay available behind the same flag ([ADR-003](../../docs/adr/ADR-003-postgresql-source-of-truth-for-seats.md)).
- Turn off Spring Modulith's per-module observation; keep HTTP, HikariCP and JVM metrics ([ADR-008](../../docs/adr/ADR-008-modulith-observation-off.md)). It costs about 14% of CPU, duplicates the per-endpoint HTTP metrics, and there is no tracing backend yet to consume its spans. Revisit when tracing is added.
- Keep pool size 10: with the conditional strategy, requests rarely wait for a connection.

## Limitations

- 1,000 buyers on one 4-vCPU instance. More buyers at once would need more instances or admission control; neither was tested.
- The median meets the target; 2 of the 10 best-configuration runs were above it (516 and 528 ms).
- The load is a closed burst: every buyer starts at the same moment and makes at most three attempts on random seats.
- Results come from one session on one pair of VMs. Absolute numbers vary between sessions; the comparisons within a session are the result.
- Payment, Kafka consumers and email are not part of this load.

## Reproduce

Build the app VM from the commit in the "Code" table, then on the load VM:

```bash
./ab-modes.sh EVENT_ID pessimistic conditional
./ab-observability.sh EVENT_ID conditional
```

See [k6/README.md](../README.md) for the procedure and [`run-series-cloud.sh`](../run-series-cloud.sh) for every option.
