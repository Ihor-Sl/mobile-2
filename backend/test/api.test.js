// Тести працюють із запущеним сервером: docker compose up --build -d --wait && npm test
import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { describe, test } from 'node:test';
import jwt from 'jsonwebtoken';

const API = process.env.API_URL ?? `http://127.0.0.1:${process.env.API_PORT || 3000}`;
const JWT_SECRET = process.env.JWT_SECRET || 'local-dev-secret-change-me';
const LOGIN_ATTEMPTS = Number(process.env.LOGIN_ATTEMPTS || 10);
const PASSWORD = 'password123';

async function call(path, { body, token, method = body === undefined ? 'GET' : 'POST', raw } = {}) {
  const res = await fetch(API + path, {
    method,
    headers: {
      'content-type': 'application/json',
      ...(token ? { authorization: `Bearer ${token}` } : {}),
    },
    body: raw ?? (body === undefined ? undefined : JSON.stringify(body)),
  });
  const text = await res.text();
  return { status: res.status, headers: res.headers, json: text ? JSON.parse(text) : null };
}

const newEmail = () => `test-${randomUUID()}@example.com`;
const register = async (email = newEmail()) =>
  (await call('/auth/register', { body: { email, password: PASSWORD } })).json.token;
const login = (email, password = PASSWORD) => call('/auth/login', { body: { email, password } });
const sync = (token, body = {}) => call('/sync', { token, body });

const timer = (uuid = randomUUID(), startedAt = 1792213500000) =>
  ({ uuid, type: 'TIMER', meditationId: null, startedAt, durationSec: 900 });
const guided = (meditationId = 'stress_relief', startedAt = 1792080900000) =>
  ({ uuid: randomUUID(), type: 'GUIDED', meditationId, startedAt, durationSec: 600 });
const favorite = (updatedAt, deletedAt = null, meditationId = 'calm_evening') =>
  ({ meditationId, addedAt: 1000, updatedAt, deletedAt });

describe('загальні відповіді сервера', () => {
  test('health повідомляє про роботу сервера і БД', async () => {
    const { status, json } = await call('/health');
    assert.equal(status, 200);
    assert.deepEqual(json, { status: 'ok' });
  });

  test('невідомий маршрут повертає 404', async () => {
    const { status, json } = await call('/unknown');
    assert.equal(status, 404);
    assert.deepEqual(json, { error: 'not_found' });
  });

  test('неправильний JSON повертає 400, завелике тіло — 413', async () => {
    assert.equal((await call('/auth/login', { method: 'POST', raw: '{"email":' })).status, 400);
    const huge = JSON.stringify({ filler: 'x'.repeat(6 * 1024 * 1024) });
    assert.equal((await call('/auth/login', { method: 'POST', raw: huge })).status, 413);
  });

  test('відповідь не розкриває технологію сервера', async () => {
    assert.equal((await call('/health')).headers.get('x-powered-by'), null);
  });
});

describe('реєстрація і вхід', () => {
  test('реєстрація повертає токен та email у нижньому регістрі', async () => {
    const email = newEmail();
    const { status, json } = await call('/auth/register', {
      body: { email: `  ${email.toUpperCase()} `, password: PASSWORD },
    });
    assert.equal(status, 201);
    assert.equal(json.email, email);
    assert.equal((await sync(json.token)).status, 200);
  });

  test('повторний email відхиляється незалежно від регістру', async () => {
    const email = newEmail();
    await register(email);
    const { status, json } = await call('/auth/register', {
      body: { email: email.toUpperCase(), password: PASSWORD },
    });
    assert.equal(status, 409);
    assert.deepEqual(json, { error: 'email_taken' });
  });

  test('одночасна реєстрація одного email створює лише один акаунт', async () => {
    const email = newEmail();
    const results = await Promise.all(
      Array.from({ length: 5 }, () => call('/auth/register', { body: { email, password: PASSWORD } })),
    );
    assert.deepEqual(results.map((r) => r.status).sort(), [201, 409, 409, 409, 409]);
  });

  test('некоректний email або пароль відхиляється', async () => {
    const bad = [
      { email: 'no-at-sign', password: PASSWORD },
      { email: 'a\u0000b@example.com', password: PASSWORD },
      { email: `${'a'.repeat(250)}@example.com`, password: PASSWORD },
      { email: newEmail(), password: 'short' },
      { email: newEmail(), password: 'я'.repeat(37) }, // 74 байти
      { email: newEmail(), password: 12345678 },
      {},
    ];
    for (const body of bad) {
      const { status, json } = await call('/auth/register', { body });
      assert.equal(status, 400, JSON.stringify(body));
      assert.deepEqual(json, { error: 'invalid_credentials_format' });
    }
  });

  test('вхід із правильним паролем успішний, з неправильним — 401', async () => {
    const email = newEmail();
    await register(email);
    assert.equal((await login(email)).status, 200);
    assert.equal((await login(email, 'wrong-password')).status, 401);
  });

  test('відповідь однакова для неіснуючого email і неправильного пароля', async () => {
    const email = newEmail();
    await register(email);
    const wrongPassword = await login(email, 'wrong-password');
    const unknownEmail = await login(newEmail());
    assert.equal(unknownEmail.status, wrongPassword.status);
    assert.deepEqual(unknownEmail.json, wrongPassword.json);
  });

  test('перебір паролів блокується, інший акаунт не страждає', async () => {
    const [email, other] = [newEmail(), newEmail()];
    await register(email);
    await register(other);
    for (let i = 0; i < LOGIN_ATTEMPTS; i++) {
      assert.equal((await login(email, 'wrong-password')).status, 401);
    }
    const blocked = await login(email);
    assert.equal(blocked.status, 429);
    assert.deepEqual(blocked.json, { error: 'too_many_requests' });
    assert.ok(Number(blocked.headers.get('retry-after')) > 0);
    assert.equal((await login(other)).status, 200);
  });
});

describe('перевірка токена', () => {
  const sign = (payload, options = {}) =>
    jwt.sign(payload, options.secret ?? JWT_SECRET, { algorithm: 'HS256', subject: options.sub ?? '1' });

  test('запит без токена або з пошкодженим токеном відхиляється', async () => {
    assert.equal((await sync()).status, 401);
    assert.equal((await sync('bad')).status, 401);
    const token = await register();
    assert.equal((await sync(`${token.slice(0, -4)}AAAA`)).status, 401);
  });

  test('токен з чужим підписом, прострочений або без підпису відхиляється', async () => {
    const { sub } = jwt.decode(await register());
    const past = Math.floor(Date.now() / 1000) - 60;
    const unsigned = jwt.sign({}, '', { algorithm: 'none', subject: sub });
    assert.equal((await sync(sign({}, { secret: 'another-secret-value', sub }))).status, 401);
    assert.equal((await sync(sign({ exp: past }, { sub }))).status, 401);
    assert.equal((await sync(unsigned)).status, 401);
    assert.equal((await sync(sign({}, { sub }))).status, 200);
  });

  test('токен неіснуючого користувача відхиляється', async () => {
    assert.equal((await sync(sign({}, { sub: '999999999' }))).status, 401);
  });
});

describe('синхронізація', () => {
  test('дані повертаються у вигляді, в якому були надіслані', async () => {
    const token = await register();
    const sessions = [guided(), timer()];
    const favorites = [favorite(100)];
    const { status, json } = await sync(token, { sessions, favorites });
    assert.equal(status, 200);
    assert.deepEqual(json, { sessions, favorites });
  });

  test('повторна відправка сесії не створює дублікат', async () => {
    const token = await register();
    const session = timer();
    await sync(token, { sessions: [session] });
    const { json } = await sync(token, { sessions: [session, session] });
    assert.deepEqual(json.sessions, [session]);
  });

  test('збережена сесія не змінюється', async () => {
    const token = await register();
    const session = timer();
    await sync(token, { sessions: [session] });
    const { json } = await sync(token, { sessions: [{ ...session, durationSec: 60 }] });
    assert.equal(json.sessions[0].durationSec, 900);
  });

  test('сесії впорядковані за часом початку', async () => {
    const token = await register();
    const { json } = await sync(token, {
      sessions: [timer(undefined, 3000), timer(undefined, 1000), timer(undefined, 2000)],
    });
    assert.deepEqual(json.sessions.map((s) => s.startedAt), [1000, 2000, 3000]);
  });

  test('для обраного перемагає новіша зміна, видалення зберігається', async () => {
    const token = await register();
    await sync(token, { favorites: [favorite(100)] });
    let { json } = await sync(token, { favorites: [favorite(200, 200)] });
    assert.equal(json.favorites[0].deletedAt, 200);
    ({ json } = await sync(token, { favorites: [favorite(150)] }));
    assert.equal(json.favorites[0].updatedAt, 200);
    assert.equal(json.favorites[0].deletedAt, 200);
    ({ json } = await sync(token, { favorites: [favorite(300)] }));
    assert.equal(json.favorites[0].deletedAt, null);
  });

  test('з кількох змін однієї медитації в запиті береться остання', async () => {
    const token = await register();
    const { status, json } = await sync(token, {
      favorites: [favorite(100), favorite(300, 300), favorite(200)],
    });
    assert.equal(status, 200);
    assert.deepEqual(json.favorites, [favorite(300, 300)]);
  });

  test('дані різних користувачів ізольовані', async () => {
    const [first, second] = [await register(), await register()];
    const session = timer();
    await sync(first, { sessions: [session], favorites: [favorite(10)] });
    assert.deepEqual((await sync(second)).json, { sessions: [], favorites: [] });
    // Той самий uuid в іншого користувача є окремим записом.
    assert.equal((await sync(second, { sessions: [session] })).json.sessions.length, 1);
  });

  test('некоректний запис відхиляє весь запит, у БД нічого не змінюється', async () => {
    const token = await register();
    const bad = [
      { sessions: [{ ...timer(), durationSec: 0 }] },
      { sessions: [{ ...timer(), durationSec: 86_401 }] },
      { sessions: [{ ...timer(), durationSec: 1.5 }] },
      { sessions: [{ ...timer(), startedAt: -1 }] },
      { sessions: [{ ...timer(), startedAt: 2 ** 60 }] },
      { sessions: [{ ...timer(), uuid: 'not-a-uuid' }] },
      { sessions: [{ ...timer(), uuid: [randomUUID()] }] },
      { sessions: [{ ...timer(), type: 'GUIDED' }] },
      { sessions: [{ ...timer(), type: 'OTHER' }] },
      { sessions: [{ ...timer(), meditationId: 'calm_evening' }] },
      { sessions: [null] },
      { sessions: 'nope' },
      { favorites: [favorite(1, null, '')] },
      { favorites: [favorite(1, null, 'a\u0000b')] },
      { favorites: [favorite(1, null, 'x'.repeat(101))] },
      { favorites: [favorite(1, -5)] },
      { favorites: [{ meditationId: 'calm_evening' }] },
    ];
    for (const body of bad) {
      const valid = { sessions: [timer()], favorites: [favorite(5, null, 'focus_5')] };
      const mixed = {
        sessions: Array.isArray(body.sessions) ? [...valid.sessions, ...body.sessions] : body.sessions ?? [],
        favorites: [...valid.favorites, ...(body.favorites ?? [])],
      };
      const { status, json } = await sync(token, mixed);
      assert.equal(status, 400, JSON.stringify(body));
      assert.deepEqual(json, { error: 'invalid_payload' });
    }
    assert.deepEqual((await sync(token)).json, { sessions: [], favorites: [] });
  });

  test('текст, схожий на SQL, зберігається як звичайні дані', async () => {
    const token = await register();
    const id = "x'); DROP TABLE sessions; --";
    const { json } = await sync(token, { favorites: [favorite(1, null, id)] });
    assert.equal(json.favorites[0].meditationId, id);
    assert.equal((await sync(token)).status, 200);
  });

  test('велика історія передається одним запитом', async () => {
    const token = await register();
    const sessions = Array.from({ length: 5000 }, (_, i) => timer(undefined, i));
    const { status, json } = await sync(token, { sessions });
    assert.equal(status, 200);
    assert.equal(json.sessions.length, 5000);
  });

  test('паралельні запити двох пристроїв не втрачають зміни', async () => {
    const email = newEmail();
    await register(email);
    const devices = [(await login(email)).json.token, (await login(email)).json.token];
    const ids = ['calm_evening', 'breathing_478', 'deep_sleep', 'focus_5', 'stress_relief'];
    const requests = Array.from({ length: 40 }, (_, i) => sync(devices[i % 2], {
      sessions: [timer()],
      // Пристрої надсилають обране в протилежному порядку
      favorites: (i % 2 ? ids : ids.toReversed()).map((id) => favorite(i + 1, null, id)),
    }));
    const statuses = (await Promise.all(requests)).map((r) => r.status);
    assert.deepEqual([...new Set(statuses)], [200]);

    const { json } = await sync(devices[0]);
    assert.equal(json.sessions.length, 40);
    assert.equal(json.favorites.length, ids.length);
    assert.ok(json.favorites.every((f) => f.updatedAt === 40));
  });
});

describe('видалення акаунта', () => {
  const remove = (token) => call('/account', { method: 'DELETE', token });

  test('без токена акаунт не видаляється', async () => {
    assert.equal((await remove()).status, 401);
  });

  test('разом з акаунтом видаляються дані, а токен стає недійсним', async () => {
    const email = newEmail();
    const token = await register(email);
    await sync(token, { sessions: [timer()], favorites: [favorite(1)] });
    assert.equal((await remove(token)).status, 204);
    assert.equal((await sync(token)).status, 401);
    assert.equal((await login(email)).status, 401);

    // Новий акаунт з тим самим email порожній, старий токен до нього не підходить.
    const fresh = await register(email);
    assert.deepEqual((await sync(fresh)).json, { sessions: [], favorites: [] });
    assert.equal((await sync(token)).status, 401);
  });

  test('інші акаунти не змінюються', async () => {
    const [first, second] = [await register(), await register()];
    const session = timer();
    await sync(second, { sessions: [session] });
    await remove(first);
    assert.deepEqual((await sync(second)).json.sessions, [session]);
  });

  test('видалення під час синхронізації завершується без внутрішніх помилок', async () => {
    const token = await register();
    const results = await Promise.all([
      ...Array.from({ length: 10 }, () => sync(token, { sessions: [timer()] })),
      remove(token),
      ...Array.from({ length: 10 }, () => sync(token, { sessions: [timer()] })),
    ]);
    const statuses = new Set(results.map((r) => r.status));
    assert.ok([...statuses].every((s) => [200, 204, 401].includes(s)), [...statuses].join());
    assert.equal((await sync(token)).status, 401);
  });
});
