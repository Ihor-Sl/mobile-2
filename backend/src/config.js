/** Налаштування сервера. Читаються зі змінних середовища один раз, під час запуску. */

function required(name) {
  const value = process.env[name];
  if (!value) throw new Error(`${name} is required`);
  return value;
}

function positiveInt(name, fallback) {
  const value = Number(process.env[name] || fallback);
  if (!Number.isInteger(value) || value <= 0) throw new Error(`${name} must be a positive integer`);
  return value;
}

export const config = {
  isProduction: process.env.NODE_ENV === 'production',
  port: positiveInt('PORT', 3000),
  databaseUrl: required('DATABASE_URL'),
  dbPoolSize: positiveInt('DB_POOL_SIZE', 10),
  jwtSecret: required('JWT_SECRET'),
  /** Невдалі спроби входу за 15 хвилин для однієї пари IP + email. */
  loginAttempts: positiveInt('LOGIN_ATTEMPTS', 10),
  /** Усі запити до /auth за 15 хвилин з однієї IP-адреси. */
  authRequests: positiveInt('AUTH_REQUESTS', 300),
};

if (config.isProduction && Buffer.byteLength(config.jwtSecret) < 32) {
  throw new Error('JWT_SECRET must be at least 32 bytes in production');
}
