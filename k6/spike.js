// Flash-sale spike: BUYERS virtual users start at once; each tries up to
// MAX_TRIES random seats (claim a hold, then confirm the sale).
//
// Env: EVENT_ID (required), BUYERS (default 1000), MAX_TRIES (default 3),
//      BASE_URL (default http://app:8080/api/v1).
// Input: data/seats.json, a JSON array of seat IDs exported before the run.

import http from 'k6/http';
import { Counter } from 'k6/metrics';
import { SharedArray } from 'k6/data';
import exec from 'k6/execution';

const BASE_URL = __ENV.BASE_URL || 'http://app:8080/api/v1';
const EVENT_ID = __ENV.EVENT_ID;
const BUYERS = Number(__ENV.BUYERS || 1000);
const MAX_TRIES = Number(__ENV.MAX_TRIES || 3);

// Seat IDs exported from the database before the run (see README).
const seats = new SharedArray('seats', () => JSON.parse(open('./data/seats.json')));

const holdsClaimed = new Counter('holds_claimed');
const holdsRejected = new Counter('holds_rejected');
const salesConfirmed = new Counter('sales_confirmed');
const salesRejected = new Counter('sales_rejected');
const unexpected = new Counter('unexpected_responses');

export const options = {
    scenarios: {
        drop: {
            executor: 'per-vu-iterations', // closed burst: every buyer clicks at the drop
            vus: BUYERS,
            iterations: 1,
            maxDuration: '3m',
        },
    },
    thresholds: {
        'http_req_duration{endpoint:hold}': ['p(95)<500', 'p(99)<1000'],
        'http_req_duration{endpoint:sale}': ['p(95)<500', 'p(99)<1000'],
        unexpected_responses: ['count==0'],
    },
};

// 409 is the normal outcome of a flash sale, not a failure.
http.setResponseCallback(http.expectedStatuses(201, 204, 409));

// Deterministic, valid UUID per buyer: no external libraries needed.
function buyerId() {
    return `00000000-0000-4000-8000-${String(exec.vu.idInTest).padStart(12, '0')}`;
}

export default function () {
    if (!EVENT_ID) throw new Error('EVENT_ID is required');
    const headers = { 'Content-Type': 'application/json', 'X-User-Id': buyerId() };

    for (let attempt = 0; attempt < MAX_TRIES; attempt++) {
        const seatId = seats[Math.floor(Math.random() * seats.length)];

        const hold = http.post(
            `${BASE_URL}/events/${EVENT_ID}/holds`,
            JSON.stringify({ seatIds: [seatId] }),
            { headers, tags: { endpoint: 'hold' } },
        );
        if (hold.status === 409) { holdsRejected.add(1); continue; }
        if (hold.status !== 201) { unexpected.add(1, { endpoint: 'hold', status: String(hold.status) }); return; }
        holdsClaimed.add(1);

        const sale = http.post(
            `${BASE_URL}/events/${EVENT_ID}/sales`,
            JSON.stringify({ holdId: hold.json('holdId'), seatIds: [seatId] }),
            { headers, tags: { endpoint: 'sale' } },
        );
        if (sale.status === 201) { salesConfirmed.add(1); return; }
        if (sale.status === 409) { salesRejected.add(1); continue; }
        unexpected.add(1, { endpoint: 'sale', status: String(sale.status) });
        return;
    }
}