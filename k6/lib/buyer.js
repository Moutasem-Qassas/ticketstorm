// One buyer in a steady stream (capacity.js, soak.js). Each iteration of the
// scenario is a new buyer; every BUYERS_PER_EVENT buyers the sale moves on to
// the next event, like a series of small flash sales.
//
// Env: BASE_URL (default http://app:8080/api/v1), BUYERS_PER_EVENT (default 1000),
//      WALK_AWAY (share of buyers who hold and leave, default 0.3), MAX_TRIES (default 3),
//      START_EVENT (index of the first event to sell, default 0: lets a measured run
//      continue after a warm-up without reusing its sold-out events).
// The calling script loads data/events.json (see sql/export-events.sql) and passes it in:
// [{ "eventId": "...", "seats": ["...", ...] }, ...], in sale order.

import http from 'k6/http';
import { Counter } from 'k6/metrics';
import exec from 'k6/execution';

export const BASE_URL = __ENV.BASE_URL || 'http://app:8080/api/v1';
export const BUYERS_PER_EVENT = Number(__ENV.BUYERS_PER_EVENT || 1000);
export const WALK_AWAY = Number(__ENV.WALK_AWAY || 0.3);
export const MAX_TRIES = Number(__ENV.MAX_TRIES || 3);
export const START_EVENT = Number(__ENV.START_EVENT || 0);

// Shared k6 options that keep the load generator light: response bodies are dropped
// unless a request asks for one, and enough VUs exist from the start that k6 doesn't
// have to create new ones (an expensive JavaScript runtime each) at the busiest moment.
export const lightOptions = {
    discardResponseBodies: true,
};
export const PRE_VUS = Number(__ENV.PRE_VUS || 400);

const holdsClaimed = new Counter('holds_claimed');
const holdsRejected = new Counter('holds_rejected');
const holdsAbandoned = new Counter('holds_abandoned');
const salesConfirmed = new Counter('sales_confirmed');
const salesRejected = new Counter('sales_rejected');
const unexpected = new Counter('unexpected_responses');

export const thresholds = {
    'http_req_duration{endpoint:hold}': ['p(95)<500', 'p(99)<1000'],
    'http_req_duration{endpoint:sale}': ['p(95)<500', 'p(99)<1000'],
    unexpected_responses: ['count==0'],
    dropped_iterations: ['count==0'],
};

// 409 is the normal outcome of a flash sale, not a failure.
http.setResponseCallback(http.expectedStatuses(201, 204, 409));

// Fails before any traffic if the seeded events can't last the whole test.
export function checkEnoughEvents(events, totalBuyers) {
    const needed = Math.ceil(totalBuyers / BUYERS_PER_EVENT);
    const available = events.length - START_EVENT;
    console.log(`buyers: ${totalBuyers}, events needed: ${needed}, events available: ${available} (from event ${START_EVENT})`);
    if (needed > available) {
        throw new Error(`Not enough events: need ${needed}, have ${available}. Seed more (TICKETSTORM_SEED_SOAKEVENTS).`);
    }
}

export function buyer(events) {
    const n = exec.scenario.iterationInTest;
    const index = START_EVENT + Math.floor(n / BUYERS_PER_EVENT);
    if (index >= events.length) {
        exec.test.abort(`Ran out of events at buyer ${n}`);
    }
    const event = events[index];
    const walksAway = Math.random() < WALK_AWAY;
    // Deterministic, valid UUID per buyer: no external libraries needed.
    const userId = `00000000-0000-4000-8000-${String(n).padStart(12, '0')}`;
    const headers = { 'Content-Type': 'application/json', 'X-User-Id': userId };

    for (let attempt = 0; attempt < MAX_TRIES; attempt++) {
        const seatId = event.seats[Math.floor(Math.random() * event.seats.length)];

        // The only response body the test reads: every script sets discardResponseBodies.
        const hold = http.post(
            `${BASE_URL}/events/${event.eventId}/holds`,
            JSON.stringify({ seatIds: [seatId] }),
            { headers, tags: { endpoint: 'hold' }, responseType: 'text' },
        );
        if (hold.status === 409) { holdsRejected.add(1); continue; }
        if (hold.status !== 201) { unexpected.add(1, { endpoint: 'hold', status: String(hold.status) }); return; }
        holdsClaimed.add(1);

        if (walksAway) { holdsAbandoned.add(1); return; } // the hold expires on its own (TTL)

        const sale = http.post(
            `${BASE_URL}/events/${event.eventId}/sales`,
            JSON.stringify({ holdId: hold.json('holdId'), seatIds: [seatId] }),
            { headers, tags: { endpoint: 'sale' } },
        );
        if (sale.status === 201) { salesConfirmed.add(1); return; }
        if (sale.status === 409) { salesRejected.add(1); continue; }
        unexpected.add(1, { endpoint: 'sale', status: String(sale.status) });
        return;
    }
}
