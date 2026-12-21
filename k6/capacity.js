// Capacity test: buyers arrive at a rate that steps up every STEP_SECONDS.
// The knee is the first step where sale p95 climbs, dropped_iterations appear,
// or HikariCP pending stops returning to 0. The soak test runs at ~70% of it.
//
// Env: START_RATE (buyers/s, default 100), STEP (default 100), STEPS (default 12),
//      STEP_SECONDS (default 30), PRE_VUS (default 400), MAX_VUS (default 3000),
//      plus everything in lib/buyer.js.
// Thresholds are reported, not enforced: crossing them is the point of this test.

import exec from 'k6/execution';
import { SharedArray } from 'k6/data';
import { buyer, checkEnoughEvents, lightOptions, PRE_VUS } from './lib/buyer.js';

// Seat IDs per event, exported from the database before the run (sql/export-events.sql).
const events = new SharedArray('events', () => JSON.parse(open('./data/events.json')));

const START_RATE = Number(__ENV.START_RATE || 100);
const STEP = Number(__ENV.STEP || 100);
const STEPS = Number(__ENV.STEPS || 12);
const STEP_SECONDS = Number(__ENV.STEP_SECONDS || 30);

// Each step: a 5 s ramp to the new rate, then hold it for the rest of the step.
const stages = [];
let totalBuyers = 0;
for (let i = 0; i < STEPS; i++) {
    const rate = START_RATE + i * STEP;
    stages.push({ target: rate, duration: '5s' }, { target: rate, duration: `${STEP_SECONDS - 5}s` });
    totalBuyers += rate * STEP_SECONDS;
}

export const options = {
    ...lightOptions,
    scenarios: {
        capacity: {
            executor: 'ramping-arrival-rate',
            startRate: START_RATE,
            timeUnit: '1s',
            stages,
            preAllocatedVUs: PRE_VUS,
            maxVUs: Number(__ENV.MAX_VUS || 3000),
        },
    },
    // One always-passing threshold per step and endpoint, so the end-of-test summary
    // shows p95 and p99 for every step separately.
    thresholds: Object.fromEntries(rates().flatMap((rate) => ['hold', 'sale'].map((endpoint) =>
        [`http_req_duration{endpoint:${endpoint},rate:${rate}}`, ['p(95)>=0']]))),
    summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
};

function rates() {
    return Array.from({ length: STEPS }, (_, i) => START_RATE + i * STEP);
}

export function setup() {
    checkEnoughEvents(events, totalBuyers);
}

export default function () {
    // Tag every request with the step's rate (the 5 s ramp counts as the new step).
    const step = Math.min(STEPS - 1, Math.floor((Date.now() - exec.scenario.startTime) / 1000 / STEP_SECONDS));
    exec.vu.metrics.tags.rate = String(START_RATE + step * STEP);
    buyer(events);
}
