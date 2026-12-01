// Навантажувальний тест: npm run test:load
import { randomUUID } from 'node:crypto';

const API = `http://127.0.0.1:${process.env.API_PORT || 3000}`;
const CONNECTIONS = Number(process.env.CONNECTIONS || 20);
const DURATION_MS = Number(process.env.DURATION_SEC || 10) * 1000;

async function call(path, { body, token } = {}) {
  const res = await fetch(API + path, {
    method: body === undefined ? 'GET' : 'POST',
    headers: {
      'content-type': 'application/json',
      ...(token ? { authorization: `Bearer ${token}` } : {}),
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await res.text();
  return { status: res.status, text };
}

const timer = (startedAt = Date.now()) =>
  ({ uuid: randomUUID(), type: 'TIMER', startedAt, durationSec: 300 });
const favorite = () => {
  const now = Date.now();
  return { meditationId: 'calm_evening', addedAt: now, updatedAt: now };
};

async function newUser(sessions) {
  const { text } = await call('/auth/register', {
    body: { email: `load-${randomUUID()}@example.com`, password: 'password123' },
  });
  const { token } = JSON.parse(text);
  if (sessions) {
    await call('/sync', { token, body: { sessions: Array.from({ length: sessions }, (_, i) => timer(i)) } });
  }
  return token;
}

const percentile = (sorted, p) => sorted[Math.min(sorted.length - 1, Math.floor(sorted.length * p))];

async function run(name, request) {
  const times = [];
  let errors = 0;
  const startedAt = performance.now();
  await Promise.all(Array.from({ length: CONNECTIONS }, async (_, i) => {
    while (performance.now() - startedAt < DURATION_MS) {
      const t = performance.now();
      const { status } = await request(i);
      times.push(performance.now() - t);
      if (status !== 200) errors++;
    }
  }));
  const seconds = (performance.now() - startedAt) / 1000;
  times.sort((a, b) => a - b);
  console.log([
    name.padEnd(42),
    `${Math.round(times.length / seconds)} req/s`.padStart(11),
    `p50 ${percentile(times, 0.5).toFixed(1)} ms`.padStart(13),
    `p95 ${percentile(times, 0.95).toFixed(1)} ms`.padStart(13),
    `p99 ${percentile(times, 0.99).toFixed(1)} ms`.padStart(13),
    `errors ${errors} / ${times.length}`.padStart(20),
  ].join('  '));
}

const users = (sessions) =>
  Promise.all(Array.from({ length: CONNECTIONS }, () => newUser(sessions)));

console.log(`${CONNECTIONS} connections, ${DURATION_MS / 1000} s per scenario`);
// Прогрів: JIT і пул з'єднань
for (let i = 0; i < 200; i++) await call('/health');

await run('GET /health', () => call('/health'));

const small = await users(50);
await run('POST /sync, 50 sessions, no changes', (i) => call('/sync', { token: small[i], body: {} }));

const large = await users(1000);
await run('POST /sync, 1000 sessions, no changes', (i) => call('/sync', { token: large[i], body: {} }));

const writers = await users(50);
const known = writers.map(() => timer());
await run('POST /sync, 50 sessions, resend + favorite', (i) =>
  call('/sync', { token: writers[i], body: { sessions: [known[i]], favorites: [favorite()] } }));

const shared = await newUser(50);
await run('POST /sync, one account on all connections', () =>
  call('/sync', { token: shared, body: { favorites: [favorite()] } }));

const fresh = await users(0);
const batch = Array.from({ length: 5000 }, (_, i) => timer(i));
const t = performance.now();
const { status } = await call('/sync', { token: fresh[0], body: { sessions: batch } });
console.log(`first sync with 5000 sessions: ${status}, ${Math.round(performance.now() - t)} ms`);
