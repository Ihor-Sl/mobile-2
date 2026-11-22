// Тести працюють із запущеним сервером: docker compose up --build -d && npm test
import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { test } from 'node:test';

const API = process.env.API_URL ?? 'http://127.0.0.1:3000';

async function call(path, { body, token } = {}) {
  const res = await fetch(API + path, {
    method: body === undefined ? 'GET' : 'POST',
    headers: {
      'content-type': 'application/json',
      ...(token ? { authorization: `Bearer ${token}` } : {}),
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  return { status: res.status, json: await res.json() };
}

const newEmail = () => `test-${randomUUID()}@example.com`;
const register = async () =>
  (await call('/auth/register', { body: { email: newEmail(), password: 'password123' } })).json.token;
const timer = (uuid = randomUUID()) =>
  ({ uuid, type: 'TIMER', meditationId: null, startedAt: 1792213500000, durationSec: 900 });
const favorite = (updatedAt, deletedAt = null) =>
  ({ meditationId: 'calm_evening', addedAt: 1000, updatedAt, deletedAt });

test('health', async () => {
  assert.deepEqual((await call('/health')).json, { status: 'ok' });
});

test('реєстрація, повторний email і вхід', async () => {
  const email = newEmail();
  const credentials = { email, password: 'password123' };
  assert.equal((await call('/auth/register', { body: credentials })).status, 201);
  assert.equal((await call('/auth/register', { body: { ...credentials, email: email.toUpperCase() } })).status, 409);
  assert.equal((await call('/auth/login', { body: credentials })).status, 200);
  assert.equal((await call('/auth/login', { body: { email, password: 'wrong-password' } })).status, 401);
  assert.equal((await call('/auth/register', { body: { email: newEmail(), password: 'short' } })).status, 400);
});

test('sync потребує токен', async () => {
  assert.equal((await call('/sync', { body: {} })).status, 401);
  assert.equal((await call('/sync', { body: {}, token: 'bad' })).status, 401);
});

test('повторна відправка сесії не створює дублікат', async () => {
  const token = await register();
  const session = timer();
  await call('/sync', { token, body: { sessions: [session] } });
  const { json } = await call('/sync', { token, body: { sessions: [session] } });
  assert.deepEqual(json.sessions, [session]);
});

test('дані різних користувачів ізольовані', async () => {
  const [first, second] = [await register(), await register()];
  const session = timer();
  await call('/sync', { token: first, body: { sessions: [session], favorites: [favorite(10)] } });
  // Той самий uuid в іншого користувача є окремим записом.
  assert.deepEqual((await call('/sync', { token: second, body: {} })).json, { sessions: [], favorites: [] });
  assert.equal((await call('/sync', { token: second, body: { sessions: [session] } })).json.sessions.length, 1);
});

test('для обраного перемагає новіша зміна, видалення зберігається', async () => {
  const token = await register();
  await call('/sync', { token, body: { favorites: [favorite(100)] } });
  let { json } = await call('/sync', { token, body: { favorites: [favorite(200, 200)] } });
  assert.equal(json.favorites[0].deletedAt, 200);
  ({ json } = await call('/sync', { token, body: { favorites: [favorite(150)] } }));
  assert.equal(json.favorites[0].updatedAt, 200);
  assert.equal(json.favorites[0].deletedAt, 200);
});

test('некоректні дані відхиляються', async () => {
  const token = await register();
  const bad = [
    { sessions: [{ ...timer(), durationSec: 0 }] },
    { sessions: [{ ...timer(), uuid: 'not-a-uuid' }] },
    { sessions: [{ ...timer(), type: 'GUIDED' }] },
    { sessions: [{ ...timer(), meditationId: 'calm_evening' }] },
    { favorites: [{ meditationId: '', addedAt: 1, updatedAt: 1 }] },
    { sessions: 'nope' },
  ];
  for (const body of bad) assert.equal((await call('/sync', { token, body })).status, 400);
});
