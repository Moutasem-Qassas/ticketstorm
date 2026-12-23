# Sustained load: capacity and a 30-minute soak (Azure)

Date: 2026-12-21

> **Result.** With buyers arriving at a steady rate, one 4-vCPU instance sustains **at least 900 buyers/s** (about 2,350 requests/s) with sale p95 of **27 ms**; two independent runs agree (26.7 and 27.4 ms). The real limit is higher: the 2-vCPU load generator ran out of CPU first. A **30-minute soak at 700 buyers/s** (3.3 million requests) sold 443,042 seats with **0 oversold and 0 failed requests**. Every server-side measurement stayed flat for the whole run, with no sign of a memory leak, and Redis stayed bounded as predicted.

## Questions

1. **Capacity:** how many buyers per second can one instance serve when they arrive steadily, rather than all at once as in the [spike test](2026-12-19-azure-sale-latency-1000.md)?
2. **Soak:** at a steady rate below that limit, does anything get worse over 30 minutes: latency, memory, the connection pool, Redis or table sizes?

## Setup

| | |
|---|---|
| Region | Azure, Central India |
| App VM | Standard_D4s_v4: 4 vCPUs (2 cores with hyper-threading), 16 GB, Intel Xeon Platinum 8272CL, Premium SSD |
| Load VM | Standard_D2ds_v4: 2 vCPUs, 8 GB, same CPU model, same virtual network |
| OS / runtime | Ubuntu 24.04, Docker Engine with Compose; Java 21, Spring Boot 4.1.3, PostgreSQL 18.7, Redis 8.8 |
| Running on the app VM | `app`, `postgres`, `redis-holds` only; k6 reaches the app on its private IP |
| Application | Conditional sale strategy, Spring Modulith module observation off, HikariCP pool 10, lock timeout 3 s |
| Load | k6 2.4.0 |

## Data

- [2026-12-21-azure-capacity.csv](2026-12-21-azure-capacity.csv): one row per step of both capacity runs, with latencies, CPU on both VMs, connection hold time and whether the step counts.
- [2026-12-21-azure-soak-700.csv](2026-12-21-azure-soak-700.csv): one row per minute of the soak and the 6 minutes after it, with latencies, CPU, connection hold time, GC, old generation after GC, and Redis keys and memory.

## Workload

- **Open model.** Buyers arrive at a fixed rate whether or not the app keeps up (k6 `ramping-arrival-rate` for capacity, `constant-arrival-rate` for the soak), so a slow app cannot reduce its own load.
- **A series of small flash sales.** Each event has 500 seats and gets exactly 1,000 buyers, then the sale moves on to the next event. Each buyer picks a random seat, tries to hold it, and makes up to three attempts.
- **Walk-aways.** 30% of buyers who get a hold leave without buying; their holds expire on their own after 5 minutes. Since about half of all buyers get no hold, this is 14.7% of all buyers.
- **Per request,** a buyer makes about 2.6 requests on average, most of them rejected holds.

## Method

- **Fresh state for each test.** The database and Redis are recreated; the app seeds the events through its normal catalog path (1,300 events took about 1.5 minutes, including startup). The runner waits until every event has its inventory seats and no event publication is pending, then runs `VACUUM ANALYZE` and exports the events.
- **Warm-up.** 100 buyers/s for 3 minutes, then a 60 s pause. The measured run starts at the first event the warm-up did not use.
- **Capacity steps.** 100 buyers/s, raised by 100 every 30 s. Every request is tagged with its step, so latency is reported per step.
- **Soak.** 700 buyers/s for 30 minutes, then 6 more minutes of sampling without load to watch the abandoned holds expire. Every request is tagged with its minute.
- **Monitors.** CPU per second on both VMs and per container; HikariCP connection hold time and pending requests, JVM CPU, GC pauses and old generation after GC every second; Redis memory and key count every 10 s; table sizes and dead rows every minute.
- **Correctness.** After each test, `sql/verify.sql` checks that sold seats equal sold allocations and that no seat was sold twice.
- **When a step counts.** A step counts only if the load VM's median CPU stayed under 80%. Above that, k6 sends requests late and its timings include its own delays.

## Correctness

| | Capacity, run 1 | Capacity, run 2 | Soak |
|---|---|---|---|
| Sold seats = sold allocations | 86,410 | 138,419 | 443,042 |
| Oversold seats | 0 | 0 | 0 |
| Failed requests | 0 of 605,173 | 0 of 996,332 | 0 of 3,301,813 |

## Capacity

| Buyers/s | Sale p95, run 1 | Sale p95, run 2 | App VM CPU | Load VM CPU | Connection hold |
|---|---|---|---|---|---|
| 100 | 8.0 ms | 8.3 ms | 13% | 13–15% | 3.4 ms |
| 300 | 8.8 ms | 8.3 ms | 27–28% | 31–34% | 3.2–3.4 ms |
| 500 | 9.0 ms | 9.6 ms | 37–39% | 49–52% | 3.6–3.7 ms |
| 700 | 13.2 ms | 15.8 ms | 46% | 61–64% | 4.1–4.3 ms |
| 800 | 19.3 ms | 22.9 ms | 51% | 68–71% | 4.3–4.4 ms |
| **900** | **26.7 ms** | **27.4 ms** | **54–57%** | **72–77%** | **4.8–5.1 ms** |

CPU is the median over each step; the ranges cover both runs. Every step of both runs is in the CSV.

**From 1,000 buyers/s, the load VM is the limit.** Its median CPU reaches 79–85% at 1,000 buyers/s and, in the second run, 100% from 1,300 buyers/s, while the app VM stays at 56–67%. From 1,300 buyers/s on, the app's CPU stops rising although the target rate keeps going up: k6 could not send more. The steps from 1,000 up therefore don't measure the app, and the 254 and 396 dropped iterations of the two runs come from there.

The second run tested a lighter load generator (response bodies discarded except the hold's, 400 VUs created up front, no live dashboard). It made no measurable difference to the load VM's CPU: k6's cost is per request, and the response bodies are small.

**Steady arrivals are much easier on the system than a burst.** In the spike, 1,000 buyers arriving at once pushed the app's CPU to its limit and sale p95 to 471 ms. Arriving steadily, 900 buyers per second keep the app at about 55% CPU and sale p95 at 27 ms. The connection hold time shows the difference: 10.7 ms per sale in the spike, 3.4–5.1 ms here.

## Soak

In 5-minute blocks (minute values from the CSV):

| Minutes | Sale p95 (k6) | Sale median (k6) | Connection hold | App VM CPU | Load VM CPU, p90 | Old gen after GC | Redis keys |
|---|---|---|---|---|---|---|---|
| 1–5 | 15–20 ms | 5.9 ms | 4.1–4.4 ms | 46% | 73% | 72 MB | rising |
| 6–10 | 19–26 ms | 6.3 ms | 4.5–5.0 ms | 48% | 74% | 103 MB | 69,000–73,000 |
| 11–15 | 20–25 ms | 5.9 ms | 4.2–4.5 ms | 49% | 81% | 103 MB | 70,000–71,000 |
| 16–20 | 20–32 ms | 6.0 ms | 4.2–4.5 ms | 49% | 86% | 103 MB | 70,000–71,000 |
| 21–25 | 30–35 ms | 5.9 ms | 4.2–4.4 ms | 49% | 92% | 104 MB | 71,000–72,000 |
| 26–30 | 27–47 ms | 6.4 ms | 4.4–6.5 ms | 49% | 94% | 105 MB | 71,000–72,000 |

Over the whole soak: sale p95 26 ms, p99 56 ms; hold p95 23 ms. 5 iterations were dropped.

### Redis

Each walk-away leaves two keys that expire after 5 minutes: the seat's hold and the buyer's set of held seats. By Little's law, the number of these keys is their arrival rate times how long they live:

> 103.7 abandoned holds/s × 300 s × 2 keys ≈ **62,000 keys**

| | Predicted | Measured |
|---|---|---|
| Keys from minute 6 on | about 62,000, flat | 69,000–73,000, flat |
| Keys 6 minutes after the load stopped | the sold-seat sets only, one per event used (1,278) | **1,278** |

The measured level is about 14% above the prediction and stayed flat for 25 minutes. The likely reason is that Redis removes expired keys gradually, so the count includes some that have expired but have not been removed yet. Every abandoned hold cleaned itself up after the load stopped.

**Redis memory grew while the key count stayed flat:** from 7 MB to 45 MB, then 27 MB after the holds expired. What remains are the sold-seat markers, which live 24 hours by design: about 60 bytes per sold seat. Redis memory therefore grows with the number of seats sold in the last 24 hours.

### PostgreSQL

| Table | After the soak | |
|---|---|---|
| `inv_seats` | 650,000 rows, 35,000 dead (5%) | Autovacuum was not needed; it starts at about 130,000 dead rows for this table |
| `inv_seat_allocations` | 443,000 rows, 115 MB | Insert-only; vacuumed regularly during the run |
| `event_publication` | 1,316 rows, unchanged | Nothing listens to `SaleConfirmed` yet, so a sale writes no publication |

## Decisions

- Publish sustained capacity as **at least 900 buyers/s**, the highest step that counts in both runs.
- 700 buyers/s for the soak: the highest rate with clear headroom on both VMs in both capacity runs.

## Limitations

- The load VM, not the app, limits the capacity test.
- The workload covers seat holds and sales only; payment, Kafka consumers and email are not part of it.

## Reproduce

Build both VMs from commit `1383747`, then on the load VM:

```bash
bash run-steady-cloud.sh --test capacity --events 260
bash run-steady-cloud.sh --test capacity --events 450 --steps 16 --no-dashboard --tag light
bash run-steady-cloud.sh --test soak --events 1300 --rate 700
```

See [k6/README.md](../README.md) for the procedure and [`run-steady-cloud.sh`](../run-steady-cloud.sh) for every option.
