import { isDbUnavailable } from './db.js';

/** Помилка з кодом відповіді, зрозумілим для додатка. */
export class HttpError extends Error {
  constructor(status, code) {
    super(code);
    this.status = status;
    this.code = code;
  }
}

/** Один рядок журналу на запит. Тіло, токен та email не записуються. */
export function requestLog(req, res, next) {
  if (req.path === '/health') return next();
  const startedAt = performance.now();
  const path = req.path;
  res.on('finish', () => {
    const ms = Math.round(performance.now() - startedAt);
    const user = req.userId ? ` user=${req.userId}` : '';
    console.log(`${new Date().toISOString()} ${req.method} ${path} ${res.statusCode} ${ms}ms${user}`);
  });
  next();
}

export const notFound = () => {
  throw new HttpError(404, 'not_found');
};

/** Перетворює будь-яку помилку на JSON-відповідь без внутрішніх подробиць. */
export function errorHandler(err, _req, res, next) {
  if (res.headersSent) return next(err);
  if (err instanceof HttpError) return res.status(err.status).json({ error: err.code });
  if (isDbUnavailable(err)) {
    console.error(`db unavailable: ${err.message}`);
    return res.status(503).json({ error: 'service_unavailable' });
  }
  // Помилки розбору тіла запиту: неправильний JSON, завеликий розмір
  if (err.status >= 400 && err.status < 500) return res.status(err.status).json({ error: 'bad_request' });
  console.error(err);
  res.status(500).json({ error: 'server_error' });
}
