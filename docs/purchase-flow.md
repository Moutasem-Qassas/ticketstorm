# TicketStorm Purchase Flow: End to End

One purchase, from the moment a buyer picks a seat to the moment the ticket arrives. Each step lists the module, what it touches, where transactions begin and end, what happens when it fails, and which decision covers it.

Transactions are labeled T0 to T4. Each is short, touches one module's tables (ADR-001), and never includes a call to another service (ADR-003).

## Overview

```mermaid
sequenceDiagram
    actor Buyer
    participant App as TicketStorm app
    participant Redis as Redis (holds)
    participant PG as PostgreSQL
    participant PSP as Mock PSP
    participant Kafka

    Buyer->>App: Select seats
    App->>Redis: Claim holds (Lua, atomic)
    Redis-->>App: Held
    App-->>Buyer: Hold ID, expires in 5 min

    Buyer->>App: Checkout (hold ID, idempotency key)
    App->>Redis: Verify and extend hold
    App->>PG: T0 create order PENDING
    App->>PG: T1a record authorization attempt
    App->>PSP: Authorize payment
    PSP-->>App: Authorized
    App->>PG: T1b record authorization result
    App->>PG: T2 lock seat, mark SOLD, insert allocation, store SaleConfirmed
    App-->>Buyer: Confirmed, ticket being issued

    App->>PSP: Capture (async, after commit)
    App->>PG: T3 record capture, store PaymentCaptured
    App->>Kafka: Publish events via outbox
    Kafka-->>App: Issue ticket, send email, update dashboard
```

## Step 0: Every request

| | |
|---|---|
| **What happens** | The JWT is validated locally against cached Keycloak keys. Per-user and per-IP rate limits are checked with Bucket4j backed by Redis (FR-10). |
| **Store** | Redis (rate-limit counters) |
| **Transaction** | None |
| **On failure** | Invalid token → `401`. Over the limit → `429` with `Retry-After`. |
| **Governed by** | FR-9 (local JWT validation, Keycloak is not called per request), FR-10 |

## Phase 1: Selecting seats

### Step 1: Claim the hold
| | |
|---|---|
| **What happens** | The buyer selects one or more seats. A single Lua script checks that none is sold or held, checks the per-user limit, and only then writes every hold key with a 5-minute TTL, the user's hold set and the event's expiry index. All or nothing. |
| **Module** | `inventory` |
| **Store** | Redis (holds instance, `noeviction`) |
| **Transaction** | None. Atomicity comes from the Lua script. |
| **On failure** | A seat already sold → `409`, nothing written. A seat already held → `409`, nothing written. Per-user limit reached → `409`, nothing written. Redis unreachable → `503`, fail closed. |
| **Returns** | A hold ID and its expiry time. |
| **Governed by** | ADR-004, FR-2, FR-10 |

## Phase 2: Checkout (synchronous, inside the buyer's request)

### Step 2: Verify and extend the hold
| | |
|---|---|
| **What happens** | Checkout requires the hold ID and an idempotency key. A Lua script confirms the hold belongs to this buyer and extends it once to a capped lifetime, so payment cannot outlive it. |
| **Store** | Redis |
| **Transaction** | None |
| **On failure** | Hold missing or expired → `409` "seat no longer held". |
| **Governed by** | ADR-004, FR-4 |

### Step 3: Create the order — T0
| | |
|---|---|
| **What happens** | `ordering` creates the order with status `PENDING`, keyed by the idempotency key. |
| **Store** | PostgreSQL, `ord_` tables |
| **Transaction** | **T0** opens and commits. |
| **On failure** | Duplicate idempotency key → the existing order is returned, no new order. |
| **Governed by** | FR-5, NFR-6 |

### Step 4: Authorize the payment — T1
| | |
|---|---|
| **What happens** | `payments` records the authorization attempt with its idempotency key (**T1a**), calls the mock PSP to authorize, then records the result (**T1b**). The money is reserved, not captured. |
| **Store** | PostgreSQL, `pay_` tables; HTTP call to the mock PSP |
| **Transaction** | T1a and T1b are two tiny transactions. **The PSP call happens between them, outside any transaction.** |
| **Resilience** | HTTP client timeouts, at most one retry with the same idempotency key, `paymentAuthorize` circuit breaker and bulkhead. |
| **On failure** | Declined → order `FAILED`, `402`. Circuit open or bulkhead full → `503`, hold kept until its TTL so the buyer can retry. Timeout with unknown outcome → order `FAILED`, and the reconciliation job later voids any authorization the PSP did make. |
| **Governed by** | ADR-005, ADR-006, NFR-4 |

### Step 5: Confirm the sale — T2 (the critical transaction)
| | |
|---|---|
| **What happens** | `inventory` locks the seat row and checks it is `AVAILABLE`, using the active FR-3 strategy: pessimistic (`SELECT ... FOR UPDATE`) or optimistic (`@Version`). It sets the seat to `SOLD`, inserts the allocation row with status `SOLD`, and stores a `SaleConfirmed` event in the event publication registry. |
| **Store** | PostgreSQL, `inv_seats`, `inv_seat_allocations`, event publication table |
| **Transaction** | **T2** opens, does all of the above, and commits. Nothing else is inside it. |
| **Backstop** | The partial unique index on `(event_id, seat_id) WHERE status = 'SOLD'` rejects a second active sale even if the locking is wrong. |
| **On failure** | Seat already sold, optimistic retries exhausted, or `DataIntegrityViolationException` from the index → T2 rolls back, `payments` voids the authorization, the order becomes `FAILED`, and the buyer gets `409` "seat no longer available". No money is captured. |
| **Governed by** | ADR-003, ADR-005, FR-3, NFR-1 |

### Step 6: Answer the buyer
| | |
|---|---|
| **What happens** | Checkout returns "purchase confirmed, ticket being issued", based directly on T2's result. On a best-effort basis, one Lua script converts the hold into sold seats: it marks the seats in the event's sold set and removes the hold keys. |
| **Store** | Redis (holds instance) |
| **Transaction** | None |
| **On failure** | The conversion fails → the hold keys expire on their own and the seats are not marked sold, so later buyers can hold them and PostgreSQL rejects their sale; the sweeper still publishes `HoldExpired`, and the waitlist ignores it because the seat is sold. |
| **Governed by** | ADR-003 (synchronous answer), ADR-004 |

**The buyer's request ends here.** Everything below happens after commit and does not affect whether the seat is sold.

## Phase 3: After commit (asynchronous, registry-backed)

### Step 7: Confirm the order
| | |
|---|---|
| **What happens** | `ordering` listens to `SaleConfirmed` and moves the order from `PENDING` to `CONFIRMED`. |
| **Store** | PostgreSQL, `ord_` tables |
| **Transaction** | Its own short transaction. |
| **On failure** | The publication stays incomplete and is resubmitted. The state machine ignores a duplicate. |
| **Governed by** | ADR-005, FR-5 |

### Step 8: Capture the payment — T3
| | |
|---|---|
| **What happens** | `payments` listens to `SaleConfirmed` in process, captures the payment at the PSP, then records the capture and stores a `PaymentCaptured` event (**T3**). |
| **Store** | HTTP call to the mock PSP, then PostgreSQL `pay_` tables |
| **Transaction** | The PSP call happens first, outside any transaction; **T3** then records the result. |
| **Resilience** | `paymentCapture` circuit breaker and bulkhead, separate from authorization. Retries come from outbox resubmission, with the same idempotency key. |
| **On failure** | The publication stays incomplete and is resubmitted with backoff. Past a fixed threshold, the sale is reversed: in one `inventory` transaction (**T4**) the allocation is set to `REVERSED` and the seat returns to `AVAILABLE`; the authorization is voided, the order becomes `FAILED`, and the buyer is notified. |
| **Safety net** | The reconciliation job captures or voids any authorization still uncaptured before the provider would expire it. |
| **Governed by** | ADR-005, ADR-006 |

### Step 9: Publish to Kafka
| | |
|---|---|
| **What happens** | `@Externalized` events are published to the order lifecycle topic, keyed by order ID. |
| **Store** | Kafka |
| **On failure** | Kafka down → publications stay incomplete and the scheduled resubmission publishes them once Kafka recovers. A crash → republished at startup. |
| **Governed by** | ADR-005 |

### Step 10: Issue the ticket
| | |
|---|---|
| **What happens** | The ticketing consumer reacts to `PaymentCaptured`, never to `SaleConfirmed`, and issues tickets with random, unguessable codes. |
| **Store** | PostgreSQL, plus the processed-events table for idempotency |
| **On failure** | Bounded retries with exponential backoff, then the dead-letter topic with an alert. If issuance cannot be completed, a refund event compensates the captured sale (FR-6). |
| **Governed by** | ADR-005, FR-5, FR-6, NFR-6 |

### Step 11: Email and dashboard
| | |
|---|---|
| **What happens** | Triggered by `PaymentCaptured`, the same event as ticket issuance: the notification consumer sends the confirmation email (Mailpit in development). The dashboard consumer updates the organizer's read model. |
| **On failure** | Each consumer is idempotent and retries with backoff, then dead-letters. A failure here never affects the order or the ticket. |
| **Governed by** | ADR-005, FR-8, FR-12, NFR-6 |

## Side path: a hold expires

| | |
|---|---|
| **What happens** | A buyer abandons checkout. The hold key expires through its TTL. Every few seconds, the sweeper atomically removes expired entries from the expiry index and returns each to exactly one instance, which publishes `HoldExpired` without querying PostgreSQL. |
| **Next** | If the event has a waitlist, `waitlist` checks in PostgreSQL that the seat is still available, then promotes the next buyer with a fresh timed hold (FR-7). If the seat was sold, it promotes no one. |
| **Governed by** | ADR-004, FR-7 |

## Transaction summary

| Transaction | Module | Tables | External call inside? |
|---|---|---|---|
| T0 | `ordering` | orders | No |
| T1a, T1b | `payments` | authorizations | No, the PSP call sits between them |
| **T2** | `inventory` | seats, allocations, event publication | No |
| T3 | `payments` | captures, event publication | No, the PSP call happens before it |
| T4 (only on reversal) | `inventory` | seats, allocations | No |

T2 is the only transaction that touches the contended seat rows, so it's the one whose length matters under load.

## Where each guarantee comes from

| Guarantee | Mechanism |
|---|---|
| No oversell | Seat row lock plus the partial unique index (ADR-003) |
| No money captured without a seat | Authorize first, capture only after T2 commits (ADR-005) |
| No ticket without captured money | Issuance triggered by `PaymentCaptured` (ADR-005) |
| No lost capture | `SaleConfirmed` stored in T2, resubmitted until handled, plus reconciliation (ADR-005) |
| No duplicate effects | Idempotency keys on payment calls, processed-event tables on consumers (NFR-6) |
| No cascade from a PSP outage | Separate circuit breakers and bulkheads, no fallback (ADR-006) |
| No missed waitlist promotion | Expiry index and atomic sweeper instead of keyspace notifications (ADR-004) |
