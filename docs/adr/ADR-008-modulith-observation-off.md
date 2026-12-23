# ADR-008: Spring Modulith Module Observation Turned Off

## Status
Accepted

## Context
Spring Modulith's observability wraps every call into a module's API in a Micrometer observation, tagged with the module and the method. It gives per-module timers now and module-level traces once a tracing backend exists (NFR-5).

Under load it turned out to be expensive. In a JFR profile of a 1,000-buyer spike, it took about 14% of the application's CPU. On every call it works out which module the class belongs to and reads `spring.application.name` from the environment again. Part of that runs inside the sale transaction, so it also keeps the row lock longer.

In an interleaved A/B test, turning it off cut connection hold time from 12.3 to 10.7 ms and sale p95 from 558 to 471 ms, and raised throughput by 9% ([results](../../k6/results/2026-12-19-azure-sale-latency-1000.md)).

For now its timers repeat what the HTTP metrics already show per endpoint, and nothing reads its spans, because there is no tracing backend yet.

## Decision
Set `management.tracing.enabled: false`, which turns the module observation off. HTTP, HikariCP and JVM metrics stay on.

## Alternatives Considered

**Keep it.** The extra visibility isn't worth 14% of the CPU while it duplicates the HTTP metrics.

**Filter it with an `ObservationPredicate`.** The module lookup and the environment read may still run before the filter is checked, so the saving is unproven.

**Wait for an upstream fix.** Both lookups could be done once and cached. That is worth reporting to Spring Modulith, but not worth waiting for.

## Consequences
- No per-module timers. Per-endpoint latency still comes from the HTTP metrics.
- The same property also controls application tracing, so adding Tempo (NFR-5) means turning it back on. That is the point to revisit this decision and measure it again with the same A/B test.
