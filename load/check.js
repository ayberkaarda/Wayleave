// Load scenarios for the public API. See docs/benchmarks.md; run them with load/run.sh.
import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';
import exec from 'k6/execution';

const scenario = __ENV.SCENARIO;
const vus = Number(__ENV.VUS || 32);
const seconds = Number(__ENV.SECONDS || 10);
const USERS = 50000;
const CHAINS = 100;
const DEPTHS = [1, 5, 10, 20];
const GROUPS = [1, 10, 90, 1000];
const [kind, size] = scenario.split(':');

// Requests that are still running at the end get their answer, but after the time that the rate is about.
const inTime = new Counter('in_time');

const main = { executor: 'constant-vus', vus, duration: `${seconds}s`, exec: 'main' };
const writer = { executor: 'constant-arrival-rate', rate: 10, duration: `${seconds}s`, preAllocatedVUs: 10, exec: 'write' };

export const options = {
  scenarios:
    kind === 'seed' ? { seed: { executor: 'shared-iterations', vus: 1, iterations: 1, maxDuration: '30m', exec: 'seed' } }
    : kind.startsWith('busy') ? { main, writer }
    : { main },
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
  thresholds: { checks: ['rate==1'], 'http_req_duration{op:main}': [] },
};

function post(path, body, op = 'main') {
  return http.post(`${__ENV.API}${path}`, JSON.stringify(body), {
    headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${__ENV.KEY}` },
    tags: { op, name: path },
    timeout: '60s',
  });
}

/** An answer that cannot be read is a wrong answer and must not end the iteration before it is counted. */
function read(r) {
  try {
    return r.json() || {};
  } catch {
    return {};
  }
}

const touch = (relationship) => ({ operation: 'TOUCH', relationship });

function change(changes, op) {
  const r = post('/v1/relationships/write', { changes }, op);
  if (r.status !== 200) throw new Error(`Write failed: ${r.status} ${r.body}`);
  return r;
}

export function seed() {
  const source = `
    type user {}
    type group { relation member: user | group#member }
    type folder { relation parent: folder  relation viewer: user | group#member  permission view = viewer + parent->view }
    type document { relation parent: folder  relation viewer: user | group#member  permission view = viewer + parent->view }`;
  const schema = http.put(`${__ENV.API}/v1/schema`, JSON.stringify({ source }), {
    headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${__ENV.KEY}` },
  });
  if (schema.status !== 200) throw new Error(`Schema failed: ${schema.status} ${schema.body}`);
  let waiting = [];
  const add = (relationship) => {
    waiting.push(touch(relationship));
    if (waiting.length === 500) flush();
  };
  const flush = () => {
    if (waiting.length) change(waiting, 'seed');
    waiting = [];
  };
  for (let i = 0; i < USERS; i++) add(`group:all#member@user:u${i}`);
  for (const depth of DEPTHS) {
    for (let c = 0; c < CHAINS; c++) {
      const folder = (n) => `folder:d${depth}c${c}n${n}`;
      add(`${folder(1)}#viewer@group:all#member`);
      for (let n = 2; n <= depth; n++) add(`${folder(n)}#parent@${folder(n - 1)}`);
      for (let x = 0; x < 10; x++) add(`document:d${depth}c${c}x${x}#parent@${folder(depth)}`);
    }
  }
  // Only the last group of each document has members.
  for (const groups of GROUPS) {
    for (let x = 0; x < 10; x++) {
      for (let g = 1; g < groups; g++) add(`document:g${groups}x${x}#viewer@group:empty${g}#member`);
      add(`document:g${groups}x${x}#viewer@group:all#member`);
    }
  }
  for (let i = 0; i < 1000; i++) add(`document:list${i}#viewer@user:lister`);
  // Relationships of others, so the tables and indexes have a realistic size.
  for (let i = 0; i < Number(__ENV.OTHERS || 150000); i++) add(`document:other${i}#viewer@user:other${i % 1000}`);
  flush();
}

export function setup() {
  // A new state, for which nothing is in memory yet.
  if (kind === 'seed') return {};
  const r = change([touch(`document:run${Date.now()}#viewer@user:run`)], 'setup');
  return { token: r.json('token') };
}

/** A different user for each request, so its answer cannot be in memory. */
function question(n) {
  const user = `user:u${n % USERS}`;
  switch (kind) {
    case 'depth':
      return [`document:d${size}c${(n + Math.floor(n / USERS)) % CHAINS}x${n % 10}`, user, true];
    case 'depth-denied':
      return [`document:d${size}c${n % CHAINS}x${n % 10}`, `user:stranger${n}`, false];
    case 'groups':
      return [`document:g${size}x${(n + Math.floor(n / USERS)) % 10}`, user, true];
    case 'groups-denied':
      return [`document:g${size}x${n % 10}`, `user:stranger${n}`, false];
    default:
      // 500 questions, again and again.
      return [`document:d10c${n % CHAINS}x0`, `user:u${n % 500}`, true];
  }
}

export function main_({ token }) {
  const n = exec.scenario.iterationInTest;
  let ok;
  if (kind === 'write') {
    const changes = [];
    for (let i = 0; i < Number(size); i++) changes.push(touch(`document:w${Date.now()}n${n}i${i}#viewer@user:writer`));
    const r = post('/v1/relationships/write', { changes });
    ok = r.status === 200;
  } else if (kind === 'list') {
    const r = post('/v1/list-resources', { type: 'document', permission: 'view', subject: 'user:lister', limit: 100 });
    ok = r.status === 200 && read(r).items?.length === 100;
  } else {
    const [resource, subject, expected] = question(n);
    // With the token, no answer of an earlier run can be used.
    const consistency =
      kind === 'busy-latest' ? { mode: 'FULL' }
      : kind === 'busy' ? { mode: 'MINIMIZE_LATENCY' }
      : { mode: 'AT_LEAST', token };
    const r = post('/v1/check', { resource, permission: 'view', subject, consistency });
    ok = r.status === 200 && read(r).allowed === expected;
  }
  check(ok, { 'right answer': (x) => x });
  if (Date.now() - exec.scenario.startTime <= seconds * 1000) inTime.add(1);
}
export { main_ as main };

export function write() {
  const changes = [touch(`document:busy${Date.now()}n${exec.scenario.iterationInTest}#viewer@user:busy`)];
  const r = post('/v1/relationships/write', { changes }, 'background');
  check(r, { 'background write': (x) => x.status === 200 });
}

export function handleSummary(data) {
  if (kind === 'seed') return { stdout: '' };
  const time = data.metrics['http_req_duration{op:main}'].values;
  const dropped = data.metrics.dropped_iterations ? data.metrics.dropped_iterations.values.count : 0;
  const cells = [time.med, time['p(95)'], time['p(99)'], time.max].map((v) => v.toFixed(2));
  return { stdout: `${scenario},${vus},${Math.round((data.metrics.in_time?.values.count ?? 0) / seconds)},${cells.join(',')},${data.metrics.checks.values.fails + dropped}\n` };
}
