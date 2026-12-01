// Перевірка відмовостійкості: npm run test:resilience
// Керує контейнерами серверної конфігурації, тому запускайте лише на тестовому стенді.
import assert from 'node:assert/strict';
import { execFile } from 'node:child_process';
import { randomUUID } from 'node:crypto';
import { promisify } from 'node:util';

const API = `http://127.0.0.1:${process.env.API_PORT || 3000}`;
const FILES = ['-f', 'docker-compose.yml', '-f', 'docker-compose.server.yml'];

const run = promisify(execFile);
const compose = (...args) => run('docker', ['compose', ...FILES, ...args]);
const inspect = async (container, format) =>
  (await run('docker', ['inspect', '-f', format, container])).stdout.trim();
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function call(path, { body, token, method = body === undefined ? 'GET' : 'POST' } = {}) {
  try {
    const res = await fetch(API + path, {
      method,
      headers: {
        'content-type': 'application/json',
        ...(token ? { authorization: `Bearer ${token}` } : {}),
      },
      body: body === undefined ? undefined : JSON.stringify(body),
      signal: AbortSignal.timeout(15_000),
    });
    const text = await res.text();
    return { status: res.status, json: text ? JSON.parse(text) : null };
  } catch {
    return { status: 0, json: null };
  }
}

async function waitFor(condition, what, timeoutMs = 60_000) {
  const startedAt = performance.now();
  while (performance.now() - startedAt < timeoutMs) {
    if (await condition()) return performance.now() - startedAt;
    await sleep(100);
  }
  throw new Error(`timeout: ${what}`);
}

const healthy = async () => (await call('/health')).status === 200;
const timer = () => ({ uuid: randomUUID(), type: 'TIMER', startedAt: Date.now(), durationSec: 300 });
const sync = (token, body = {}) => call('/sync', { token, body });
const countSessions = async (token) => (await sync(token)).json.sessions.length;

const results = [];
async function scenario(name, fn) {
  try {
    const details = await fn();
    results.push(true);
    console.log(`✔ ${name}${details ? ` — ${details}` : ''}`);
  } catch (error) {
    results.push(false);
    console.log(`✘ ${name} — ${error.message}`);
  }
}

await waitFor(healthy, 'server is healthy');
const email = `resilience-${randomUUID()}@example.com`;
const credentials = { email, password: 'password123' };
const { token } = (await call('/auth/register', { body: credentials })).json;
await sync(token, { sessions: [timer(), timer()] });

await scenario('БД зупинено: API працює і відповідає 503', async () => {
  const startedAt = await inspect('meditation-api-1', '{{.State.StartedAt}}');
  await compose('stop', 'db');
  assert.equal((await call('/health')).status, 503);
  assert.equal((await sync(token)).status, 503);
  assert.equal((await call('/auth/login', { body: credentials })).status, 503);
  assert.equal(await inspect('meditation-api-1', '{{.State.Running}}'), 'true');
  assert.equal(await inspect('meditation-api-1', '{{.State.StartedAt}}'), startedAt, 'API restarted');
});

await scenario('БД запущено: з’єднання відновлюються, токен лишається дійсним', async () => {
  await compose('start', 'db');
  const ms = await waitFor(healthy, 'recovery after db start');
  assert.equal(await countSessions(token), 2);
  return `відновлення за ${(ms / 1000).toFixed(1)} с`;
});

await scenario('аварійне завершення БД під навантаженням: API не зупиняється', async () => {
  const startedAt = await inspect('meditation-api-1', '{{.State.StartedAt}}');
  let active = true;
  const statuses = new Set();
  const workers = Array.from({ length: 8 }, async () => {
    while (active) statuses.add((await sync(token, { sessions: [timer()] })).status);
  });
  await sleep(500);
  await compose('kill', 'db');
  await sleep(500);
  await compose('start', 'db');
  await waitFor(healthy, 'recovery after db kill');
  active = false;
  await Promise.all(workers);
  assert.ok([...statuses].every((s) => [200, 503].includes(s)), `statuses: ${[...statuses]}`);
  assert.equal(await inspect('meditation-api-1', '{{.State.StartedAt}}'), startedAt, 'API restarted');
  return `коди відповідей: ${[...statuses].sort().join(', ')}`;
});

await scenario('підтверджені записи не втрачаються після аварії БД', async () => {
  const confirmed = [];
  let active = true;
  const worker = (async () => {
    while (active) {
      const session = timer();
      if ((await sync(token, { sessions: [session] })).status === 200) confirmed.push(session.uuid);
    }
  })();
  await sleep(500);
  await compose('kill', 'db');
  await compose('start', 'db');
  await waitFor(healthy, 'recovery after db kill');
  active = false;
  await worker;
  const stored = new Set((await sync(token)).json.sessions.map((s) => s.uuid));
  assert.ok(confirmed.length > 0);
  assert.equal(confirmed.filter((uuid) => !stored.has(uuid)).length, 0);
  return `${confirmed.length} із ${confirmed.length} записів на місці`;
});

await scenario('аварійне завершення API: контейнер перезапускається автоматично', async () => {
  const before = Number(await inspect('meditation-api-1', '{{.RestartCount}}'));
  // SIGKILL процесу ззовні контейнера: docker kill вимкнув би автоматичний перезапуск
  const pid = await inspect('meditation-api-1', '{{.State.Pid}}');
  await run('docker', ['run', '--rm', '--pid=host', '--user', 'root', 'meditation-api', 'kill', '-9', pid]);
  const ms = await waitFor(
    async () => Number(await inspect('meditation-api-1', '{{.RestartCount}}')) > before && await healthy(),
    'api restart',
  );
  return `відновлення за ${(ms / 1000).toFixed(1)} с`;
});

await scenario('зупинка API завершує поточні запити (код виходу 0)', async () => {
  // Блокування рядка користувача на 3 с гарантує, що запит ще виконується під час зупинки
  const lock = run('docker', ['compose', ...FILES, 'exec', '-T', 'db', 'psql', '-U', 'meditation', '-c',
    `BEGIN; SELECT 1 FROM users WHERE email = '${email}' FOR UPDATE; SELECT pg_sleep(3); COMMIT`]);
  await sleep(1_000);
  const pending = sync(token, { sessions: [timer()] });
  await sleep(300);
  const startedAt = performance.now();
  await compose('stop', 'api');
  const ms = performance.now() - startedAt;
  assert.equal((await pending).status, 200);
  assert.equal(await inspect('meditation-api-1', '{{.State.ExitCode}}'), '0');
  await lock.catch(() => {});
  await compose('up', '-d', '--wait');
  return `${(ms / 1000).toFixed(1)} с`;
});

await scenario('перестворення контейнерів: дані зберігаються в томі', async () => {
  const before = await countSessions(token);
  await compose('down');
  await compose('up', '-d', '--wait');
  assert.equal(await countSessions(token), before);
  return `сесій: ${before}`;
});

await scenario('резервна копія відновлює видалений акаунт', async () => {
  const before = await countSessions(token);
  await compose('exec', '-T', 'db', 'pg_dump', '-U', 'meditation', '-Fc', '-f', '/tmp/meditation.dump', 'meditation');
  assert.equal((await call('/account', { method: 'DELETE', token })).status, 204);
  assert.equal((await sync(token)).status, 401);
  await compose('exec', '-T', 'db', 'pg_restore', '-U', 'meditation', '-d', 'meditation',
    '--clean', '--if-exists', '--single-transaction', '/tmp/meditation.dump');
  assert.equal(await countSessions(token), before);
  return `сесій: ${before}`;
});

const passed = results.filter(Boolean).length;
console.log(`\n${passed} із ${results.length}`);
process.exit(passed === results.length ? 0 : 1);
