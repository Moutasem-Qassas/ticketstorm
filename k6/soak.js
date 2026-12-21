// Soak test: buyers arrive at a constant RATE for DURATION; 30% hold a seat and
// walk away (their holds expire on their own). Looks for anything that gets
// slowly worse: latency drift, heap, Redis memory and keys, table sizes.
//
// Env: RATE (buyers/s, required: ~70% of the knee from capacity.js),
//      DURATION_MINUTES (default 30), PRE_VUS (default 400), MAX_VUS (default 3000),
//      plus everything in lib/buyer.js.
// Each request is tagged with its minute, so latency drift can be read from the summary.

import exec from 'k6/execution';
import { SharedArray } from 'k6/data';
import { buyer, checkEnoughEvents, lightOptions, PRE_VUS, thresholds } from './lib/buyer.js';

// Seat IDs per event, exported from the database before the run (sql/export-events.sql).
const events = new SharedArray('events', () => JSON.parse(open('./data/events.json')));

const RATE = Number(__ENV.RATE);
const DURATION_MINUTES = Number(__ENV.DURATION_MINUTES || 30);
if (!RATE) throw new Error('RATE is required');

const minutes = Array.from({ length: DURATION_MINUTES }, (_, i) => i + 1);

export const options = {
    ...lightOptions,
    scenarios: {
        soak: {
            executor: 'constant-arrival-rate',
            rate: RATE,
            timeUnit: '1s',
            duration: `${DURATION_MINUTES}m`,
            preAllocatedVUs: PRE_VUS,
            maxVUs: Number(__ENV.MAX_VUS || 3000),
        },
    },
    thresholds: {
        ...thresholds,
        // Always-passing, one per minute: makes the summary list p95 minute by minute.
        ...Object.fromEntries(minutes.flatMap((m) => ['hold', 'sale'].map((endpoint) =>
            [`http_req_duration{endpoint:${endpoint},minute:${m}}`, ['p(95)>=0']]))),
    },
    summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
};

export function setup() {
    checkEnoughEvents(events, RATE * DURATION_MINUTES * 60);
}

export default function () {
    const minute = 1 + Math.floor((Date.now() - exec.scenario.startTime) / 60000);
    exec.vu.metrics.tags.minute = String(Math.min(minute, DURATION_MINUTES));
    buyer(events);
}
