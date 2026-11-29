# ADR-006: Resilience4j Only at the Payment Provider Boundary

## Status
Accepted

## Context
The mock payment provider is the only separate service on the purchase path (ADR-005). It can be slow, fail or time out, and an outage there must not spread to the rest of the system (NFR-4).

Authorization happens inside the buyer's request, so its timeouts and retries count against the checkout latency target (NFR-2). Capture runs after the sale is committed, so it can wait longer. Neither should be able to slow down the other.

Virtual threads have no built-in backpressure (ADR-002). If the provider slows down, thousands of checkouts could pile up waiting on it, each holding seats and memory.

A timed-out payment call has an unknown outcome: the provider may have processed it anyway. Retrying is only safe because every call carries an idempotency key (NFR-6).

The other dependencies already have their failure behavior defined: PostgreSQL decides every sale and has nothing to fall back to (ADR-003), Redis fails closed (ADR-004), Kafka sits behind the outbox (ADR-005), and Keycloak isn't called per request because tokens are validated locally.

## Decision
Resilience4j wraps calls to the payment provider and nothing else.

**Authorize and capture are configured separately.** Each has its own circuit breaker and bulkhead, `paymentAuthorize` and `paymentCapture`. Sharing them would let a backlog of captures fill the bulkhead and block new sales, and one open circuit would stop captures from catching up during a partial outage.

**Timeouts are set on the HTTP client.** Resilience4j's `TimeLimiter` isn't used, because it works with asynchronous futures and checkout is plain blocking code on virtual threads.

**Retries are short and safe.** Authorization is retried at most once, with a short random backoff, to stay inside the latency budget. Capture isn't retried by Resilience4j at all; a failed capture leaves its event publication incomplete, and the outbox retries it (ADR-005). Every retry reuses the original idempotency key, and calls rejected by an open circuit are never retried.

**Circuit breakers fail fast.** A breaker opens when the failure rate or the share of slow calls crosses a threshold. While `paymentAuthorize` is open, checkout immediately returns "payment unavailable" instead of waiting for timeouts. The buyer keeps the hold until it expires normally (ADR-004), so they can try again once the provider is back.

**Recovery is automatic.** After a set wait, the breaker goes half-open and lets a few trial calls through. If they succeed, it closes; if they fail, it opens again.

**Bulkheads limit how many calls are in flight.** A semaphore bulkhead per call type rejects extra calls immediately when the provider slows down, which gives the application the backpressure virtual threads don't.

**A full bulkhead doesn't trip the breaker.** With Spring Boot's default order, Retry wraps CircuitBreaker, which wraps Bulkhead. Every retry attempt is recorded by the breaker, which is intended. But because the bulkhead sits inside the breaker, `BulkheadFullException` is excluded from the breaker's recorded failures: a full bulkhead means the application is protecting itself, not that the provider failed, and counting it would turn a traffic spike into an outage.

**There is no fallback.** A failed payment is a failed payment.

## Alternatives Considered

### Alternative 1: Resilience4j on every dependency
A circuit breaker around PostgreSQL or Redis adds nothing: PostgreSQL has no fallback because it decides every sale, and Redis already fails closed. It would mostly hide real errors behind generic ones.

### Alternative 2: Timeouts and Spring Retry, no circuit breaker
Simpler, but during an outage every checkout would still wait out its full timeout before failing, tying up threads, memory and seats. That is the cascade NFR-4 is about.

### Alternative 3: One breaker and bulkhead for all payment calls
Less to configure, and one provider is arguably either up or down. But authorize and capture have different budgets, and sharing lets captures starve new sales.

### Alternative 4: A service mesh
Out of scope for this project, and a mesh can't see idempotency keys or tell authorize from capture, so it can't apply different rules to each.

## Consequences

### Positive
A provider outage stays contained: checkouts get a quick, clear error, buyers keep their holds, and nothing else slows down.

A capture backlog can never block new sales.

The bulkhead adds the backpressure that ADR-002 left missing, without tripping the breaker by itself.

All resilience logic sits at one boundary, so it's easy to test and tune.

### Negative
**The thresholds are guesses until measured.** *Mitigation:* the benchmark runs against a mock provider with injected latency and failures, and the timeouts, thresholds and bulkhead sizes are tuned from the results.

**Two sets of settings to tune.** *Mitigation:* both are exported through Micrometer and shown side by side in Grafana.

**One retry on authorization is tight.** A provider that is slow but healthy will cause some checkouts to fail that a longer retry might have saved. That's a deliberate trade: the latency budget wins, and the buyer can retry while the hold lasts.

**Outcomes can still be unknown.** A timed-out authorization may have gone through at the provider. *Mitigation:* the idempotency key makes the retry safe, and the reconciliation job in `payments` (ADR-005) voids any authorization that never became a sale.
