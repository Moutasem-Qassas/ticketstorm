# ADR-002: Virtual Threads over WebFlux

## Status
Accepted. Amended 2026-12-20: measured under load (see [Amendments](#amendments)).

## Context
During a flash sale, thousands of requests arrive at once, and almost all of their time is spent waiting: on PostgreSQL, on Redis, on the payment provider. The application is I/O-bound, not CPU-bound.

The libraries TicketStorm depends on are blocking: JDBC, JPA and Hibernate, Flyway, Spring Security and Testcontainers. In particular, the two locking strategies in FR-3 rely on JPA's `@Lock(PESSIMISTIC_WRITE)` and `@Version`.

The code also has to stay easy to debug, because the hardest bugs in this system will be concurrency bugs.

## Decision
TicketStorm uses Spring MVC on Java 21 virtual threads, enabled with `spring.threads.virtual.enabled=true`.

A virtual thread runs on an ordinary OS thread, called its carrier, only while it is doing work. When it blocks on I/O, the JVM parks it and frees the carrier for another virtual thread. Blocking calls therefore stop tying up OS threads, and the application can have tens of thousands of requests in flight while keeping plain, sequential code.

Virtual threads don't make a single request faster. They let many more requests wait at the same time.

## Alternatives Considered

### Alternative 1: WebFlux
WebFlux serves requests from a small pool of event-loop threads using non-blocking pipelines. It scales well, uses little memory and has backpressure built in.

The cost is the programming model. Reactive code is harder to write and much harder to debug, because a request is spread across a pipeline instead of a call stack. To be non-blocking all the way down, it needs R2DBC instead of JDBC. R2DBC has no JPA, so `@Version` and `@Lock(PESSIMISTIC_WRITE)` would have to be rebuilt by hand with SQL and manual version checks, and those two mechanisms are the core of FR-3. Wrapping JDBC calls in a `boundedElastic` scheduler avoids that, but brings back blocking threads and gives up the point of going reactive.

### Alternative 2: Spring MVC on platform threads
The classic model works with every library, but concurrency is capped by the servlet thread pool, about 200 threads in Tomcat by default. During a spike, everything above that waits in a queue. Making the pool much larger isn't practical, because every platform thread carries a large stack and adds OS context switching.

### Alternative 3: Spring MVC with `@Async` or `CompletableFuture`
Handing blocking work to a background pool frees the servlet thread, but it only moves the limit to the background pool, while adding callbacks and broken-up stack traces. It also only works if the controller returns the `CompletableFuture`; calling `get()` or `join()` inside the controller blocks the servlet thread anyway.

## Consequences

### Positive
Every blocking library keeps working unchanged, including the JPA locking that FR-3 depends on.

One request runs on one thread, so stack traces stay readable and failures are easy to place.

The decision can be checked with data: the same k6 scenario runs on virtual threads and on platform threads, on the same machine.

### Negative
**The bottleneck moves to the connection pool.** Thousands of in-flight requests now compete for a HikariCP pool of a few dozen connections; the queue moved rather than disappeared. *Mitigation:* HikariCP pending connections and acquisition time are tracked in Grafana, and the pool is sized from benchmark results.

**Pinning.** On Java 21, a virtual thread that blocks inside a `synchronized` block, or in native code, can't release its carrier. *Mitigation:* `ReentrantLock` instead of `synchronized` around blocking calls, and the `jdk.VirtualThreadPinned` JFR event during benchmarks to catch anything left, mostly inside libraries. Java 24 removed `synchronized` pinning (JEP 491), so this goes away with a JDK upgrade.

**CPU-heavy work gains nothing.** A virtual thread that is computing keeps its carrier busy. *Mitigation:* heavy work, such as building ticket PDFs or dashboard figures, runs in Kafka consumers, off the request path.

**No built-in backpressure.** Nothing stops the application from accepting more work than it can finish. *Mitigation:* per-user and per-IP rate limits (FR-10), and a bulkhead on payment calls (ADR-006).

## Amendments

### 2026-12-20: Measured under load

Two JFR profiles taken during 1,000-buyer spikes on a 4-vCPU VM recorded no `jdk.VirtualThreadPinned` events.

The queue moved the way the consequences above predicted. First, requests waited for the connection pool: up to about 400 pending at once. Once the sale transaction got shorter (ADR-003), they mostly stopped waiting for connections, and the limit became the CPU. During a spike the application uses nearly all of its 4 vCPUs while PostgreSQL stays under 40%. From here, latency depends on how much CPU each request costs, which is why ADR-008 removes a per-call cost from the purchase path ([results](../../k6/results/2026-12-19-azure-sale-latency-1000.md)).

