import pg from 'pg';
import { config } from './config.js';

// BIGINT (OID 20) повертаємо числом: часові мітки в мс вміщуються в Number.
pg.types.setTypeParser(20, Number);

export const pool = new pg.Pool({
  connectionString: config.databaseUrl,
  max: config.dbPoolSize,
  connectionTimeoutMillis: 3_000,
  idleTimeoutMillis: 30_000,
  statement_timeout: 10_000,
});

// Обірване з'єднання пул замінить новим; без обробника подія зупинила б процес.
const onConnectionError = (error) => console.error(`db connection lost: ${error.message}`);
pool.on('error', onConnectionError);

/** Виконує fn в одній транзакції. */
export async function inTransaction(fn) {
  const client = await pool.connect();
  client.on('error', onConnectionError);
  let isBroken = false;
  try {
    await client.query('BEGIN');
    const result = await fn(client);
    await client.query('COMMIT');
    return result;
  } catch (error) {
    await client.query('ROLLBACK').catch(() => { isBroken = true; });
    throw error;
  } finally {
    client.off('error', onConnectionError);
    client.release(isBroken);
  }
}

// Коди PostgreSQL: сервер зупиняється, запускається або не має вільних з'єднань.
const UNAVAILABLE_CODES = new Set([
  'ECONNREFUSED', 'ECONNRESET', 'ENOTFOUND', 'EAI_AGAIN', 'ETIMEDOUT', 'EHOSTUNREACH',
  '57P01', '57P02', '57P03', '53300',
]);

/** true, якщо запит не виконано через недоступність БД і його варто повторити. */
export const isDbUnavailable = (error) =>
  UNAVAILABLE_CODES.has(error?.code) ||
  /^(Connection terminated|timeout exceeded when trying to connect)/.test(error?.message ?? '');
