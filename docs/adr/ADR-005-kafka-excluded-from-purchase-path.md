# ADR-005: Kafka Stays Out of the Purchase Path

## Status
Accepted

## Context
ADR-003 requires checkout to answer the buyer within the request, which is why it rejected Kafka as the place where seats are sold. Kafka is still part of the system, so its role needs a clear boundary, or it will creep into the purchase path over time.

No money may be captured from a buyer who doesn't get a seat. Because holds are advisory (ADR-004), a seat can still be lost after a hold is granted: the hold can expire during payment, another buyer can win the lock, or the unique index can reject the sale.

Several things happen after a sale but don't need to finish before the buyer gets an answer: issuing tickets (FR-5), sending email (FR-8), updating the organizer dashboard (FR-12), and refunding when ticket issuance keeps failing (FR-6). Their failures must never affect whether a seat is sold.

Events about one order must be handled in the order they happened; a refund processed before the confirmation it reverses would corrupt the order.

ADR-001 has modules communicate through events so they can be extracted later. Events that will cross a service boundary must survive crashes, be replayable, and reach consumers in other processes.

## Decision
Kafka only carries events published **after** a sale is committed. It never sits between a checkout request and its response.

### The purchase path
Up to the sale, checkout is synchronous:

1. Confirm the buyer's hold in Redis (ADR-004).
2. Create the order as `PENDING` in the `ordering` module.
3. Authorize the payment with the mock payment provider. The money is reserved, not taken. The call happens outside any database transaction, and `payments` records the authorization in its own table.
4. Confirm the sale in a short PostgreSQL transaction (ADR-003), which also stores a `SaleConfirmed` event in the event publication registry.
5. Respond to the buyer.

If step 4 fails, checkout voids the authorization and nothing is captured.

### Capture after the sale
Capture isn't part of the request. The `payments` module captures the payment in an asynchronous listener on `SaleConfirmed`, running in the same process; Kafka only gets involved once `payments` is extracted. Because `SaleConfirmed` is stored in the same transaction as the sale, the publication registry is the durable record that a capture is owed: if the application crashes right after the commit, the event is still incomplete and gets resubmitted.

A failed capture is retried through that same resubmission. If it keeps failing, the sale is reversed: the seat is released, the authorization voided and the buyer notified. A reconciliation job in `payments` also looks for authorizations still uncaptured well before the provider would expire them, and captures or voids each one.

Once the money is captured, `payments` publishes `PaymentCaptured`. Ticket issuance and the confirmation email listen to `PaymentCaptured`, not `SaleConfirmed`, so a ticket never exists before the money does, and a reversed sale never leaves a ticket behind.

### Where the saga went
With payment inside checkout, there is no order-payment saga running over Kafka. Authorization and seat confirmation are coordinated by the checkout code, and a failed confirmation voids the authorization. Capture follows the commit, and a capture that keeps failing reverses the sale. What's left for Kafka is compensation after the fact: if ticket issuance still fails after its retries and the dead-letter topic, a refund event reverses the sale (FR-6).

### Getting events to Kafka
Events reach Kafka through a transactional outbox: Spring Modulith's event publication registry stores each event in the same transaction as the change, and `@Externalized` sends it to Kafka after the commit.

The outbox only guarantees delivery if failed publications are retried, and Spring Modulith doesn't do that by default. Two things are switched on:

- `spring.modulith.events.republish-outstanding-events-on-restart=true`, so publications left incomplete by a crash are resubmitted at startup;
- a scheduled job that resubmits failed publications through Modulith's `FailedEventPublications` API, with Modulith's staleness monitor (`spring.modulith.events.staleness.*`) marking publications stuck in processing as failed. Events held up by a Kafka outage go out once Kafka recovers, without a restart.

Modulith tracks in-progress and failed publications separately, so the job never resubmits an event that is still being processed. It doesn't stop two instances from resubmitting the same failed event at the same moment; consumer idempotency makes that harmless.

### Ordering and duplicates
All order lifecycle events go to one topic, keyed by order ID, so every event for an order lands on the same partition and stays in sequence. As a safety net, consumers check each event against the order state machine (FR-5), and an event that arrives before the step it depends on is retried rather than applied.

Retries are limited, because one partition carries many orders, and an event retried forever would block all of them. After a few attempts with exponential backoff, the event goes to a dead-letter topic and the consumer moves on. Later events for the same order fail the state check and follow it there, so they can be replayed together once the problem is fixed. Anything landing in a dead-letter topic raises an alert. Spring Kafka's non-blocking retry topics aren't used, because they process a retried event after the ones that came after it.

Every consumer records the IDs of events it has processed in a table with a unique constraint, so a redelivered event does nothing (NFR-6).

## Alternatives Considered

### Alternative 1: Kafka inside the purchase path
Already rejected in ADR-003: the buyer would have to poll for the result, and one partition would cap throughput for the biggest event.

### Alternative 2: Charge first, refund on failure
Capturing before confirming the seat is simpler, but every lost lock race turns into a real charge followed by a refund, which can take days to reach the buyer.

### Alternative 3: Mark the seat pending, then charge
Setting the seat to `PENDING` in PostgreSQL before charging settles the lock race before any money moves. But every sale then hits the contention point twice, and a hung payment leaves the seat stuck until a timeout and a cleanup job release it.

### Alternative 4: Capture inside the request, tracked by a status column
Capturing synchronously and recording `AUTHORIZED` and `CAPTURED` in the sale transaction would also leave a durable marker, but it writes `payments` data inside `inventory`'s transaction, coupling two modules in one transaction, which ADR-001 rules out.

### Alternative 5: Issue tickets on `SaleConfirmed`
Tickets would arrive a little sooner, but issuance would race the capture. A capture that later failed would reverse the sale while the buyer still had a valid ticket and a confirmation email, which would need its own revocation flow.

### Alternative 6: In-process events only
Spring Modulith's in-process events are enough while everything runs in one application. But they can't reach an extracted service, can't be replayed to rebuild the dashboard, and give no buffering between modules.

### Alternative 7: Do post-sale work inside checkout
Sending the email or issuing tickets during checkout would add their latency and failures to every purchase; a slow mail server would directly hurt checkout latency (NFR-2).

## Consequences

### Positive
No money is captured without a seat. A lost race only voids an authorization, so it needs no refund. The buyer may briefly see a pending authorization on their statement until it's voided.

No ticket exists without captured money.

A crash can't lose a capture: the registry records the debt in the same transaction as the sale, and reconciliation catches anything else.

A Kafka outage doesn't stop sales; events wait in the outbox until Kafka is back.

Checkout latency depends only on Redis, the authorization call and PostgreSQL, which keeps latency measurements clean.

Post-sale modules, starting with notifications, already talk through Kafka, so extracting them is mostly deployment work.

### Negative
**The seat is confirmed before the money is captured.** For a short time, a sold seat has only an authorization behind it, and a capture that keeps failing reverses a sale the buyer was told succeeded. *Mitigation:* capture rarely fails once authorization has succeeded; when it does, the buyer is told immediately and the seat goes back on sale.

**Two payment calls instead of one.** *Mitigation:* both carry idempotency keys, and only authorization is on the request path.

**Post-sale state lags slightly.** A buyer may see "purchase confirmed" a moment before the payment is captured and the ticket exists. *Mitigation:* the response says the ticket is on its way.

**Every consumer will see some events twice.** *Mitigation:* idempotent consumers, tested by replaying events in integration tests.

**The outbox adds writes to the busiest transaction.** Each sale inserts a publication row in the same transaction ADR-003 calls the contention point, and updates it once the event is handled; completed rows would pile up and slow inserts over time. *Mitigation:* one event per sale, completed publications deleted or archived through Modulith's completion mode, and checkout benchmarked with and without the outbox.

**More moving parts.** Kafka, the resubmission job and the reconciliation job all run off the critical path but still need watching. *Mitigation:* a single KRaft broker in development, and alerts on dead-letter topics, stale publications and uncaptured authorizations.
