import bcrypt from 'bcryptjs';
import { Router } from 'express';
import { ipKeyGenerator, rateLimit } from 'express-rate-limit';
import jwt from 'jsonwebtoken';
import { config } from './config.js';
import { pool } from './db.js';
import { HttpError } from './http.js';
import { parseCredentials } from './validation.js';

// Порівнюємо з цим хешем, коли користувача немає, щоб час відповіді не видавав існування email.
const DUMMY_HASH = bcrypt.hashSync('dummy-password', 10);

const issueToken = (user) => ({
  token: jwt.sign({ email: user.email }, config.jwtSecret, {
    subject: String(user.id),
    expiresIn: '30d',
    algorithm: 'HS256',
  }),
  email: user.email,
});

const limiter = (options) => rateLimit({
  windowMs: 15 * 60_000,
  standardHeaders: 'draft-7',
  legacyHeaders: false,
  handler: (_req, _res, next) => next(new HttpError(429, 'too_many_requests')),
  ...options,
});

const authLimiter = limiter({ limit: config.authRequests });

/** Рахує лише невдалі спроби входу в один акаунт, тому не заважає звичайному входу. */
const loginLimiter = limiter({
  limit: config.loginAttempts,
  skipSuccessfulRequests: true,
  requestWasSuccessful: (_req, res) => res.statusCode !== 401,
  keyGenerator: (req) => `${ipKeyGenerator(req.ip)}|${String(req.body?.email).trim().toLowerCase()}`,
});

export const authRouter = Router();
authRouter.use(authLimiter);

authRouter.post('/register', async (req, res) => {
  const credentials = parseCredentials(req.body);
  if (!credentials) throw new HttpError(400, 'invalid_credentials_format');

  const hash = await bcrypt.hash(credentials.password, 10);
  const { rows } = await pool.query(
    `INSERT INTO users (email, password_hash) VALUES ($1, $2)
     ON CONFLICT (email) DO NOTHING RETURNING id, email`,
    [credentials.email, hash],
  );
  if (!rows[0]) throw new HttpError(409, 'email_taken');
  res.status(201).json(issueToken(rows[0]));
});

authRouter.post('/login', loginLimiter, async (req, res) => {
  const credentials = parseCredentials(req.body);
  if (!credentials) throw new HttpError(401, 'wrong_credentials');

  const { rows } = await pool.query(
    'SELECT id, email, password_hash FROM users WHERE email = $1',
    [credentials.email],
  );
  const user = rows[0];
  const matches = await bcrypt.compare(credentials.password, user?.password_hash ?? DUMMY_HASH);
  if (!user || !matches) throw new HttpError(401, 'wrong_credentials');
  res.json(issueToken(user));
});

function verifyToken(header) {
  try {
    const token = header?.replace(/^Bearer /, '') ?? '';
    return jwt.verify(token, config.jwtSecret, { algorithms: ['HS256'] }).sub;
  } catch {
    throw new HttpError(401, 'unauthorized');
  }
}

/** Перевіряє JWT і наявність користувача (акаунт могли видалити з іншого пристрою). */
export async function requireAuth(req, _res, next) {
  const userId = verifyToken(req.get('authorization'));
  const { rowCount } = await pool.query('SELECT 1 FROM users WHERE id = $1', [userId]);
  if (!rowCount) throw new HttpError(401, 'unauthorized');
  req.userId = userId;
  next();
}
