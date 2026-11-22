import bcrypt from 'bcryptjs';
import { Router } from 'express';
import jwt from 'jsonwebtoken';
import { pool } from './db.js';

const JWT_SECRET = process.env.JWT_SECRET;
if (!JWT_SECRET) throw new Error('JWT_SECRET is required');

const EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
// Порівнюємо з цим хешем, коли користувача немає, щоб час відповіді не видавав існування email.
const DUMMY_HASH = bcrypt.hashSync('dummy-password', 10);

const issueToken = (user) => ({
  token: jwt.sign({ email: user.email }, JWT_SECRET, {
    subject: String(user.id),
    expiresIn: '30d',
    algorithm: 'HS256',
  }),
  email: user.email,
});

function readCredentials(body) {
  const email = typeof body?.email === 'string' ? body.email.trim().toLowerCase() : '';
  const password = typeof body?.password === 'string' ? body.password : '';
  // bcrypt враховує лише перші 72 байти пароля.
  const valid = EMAIL.test(email) && email.length <= 254 &&
    password.length >= 8 && Buffer.byteLength(password) <= 72;
  return valid ? { email, password } : null;
}

export const authRouter = Router();

authRouter.post('/register', async (req, res) => {
  const credentials = readCredentials(req.body);
  if (!credentials) return res.status(400).json({ error: 'invalid_credentials_format' });

  const hash = await bcrypt.hash(credentials.password, 10);
  const { rows } = await pool.query(
    `INSERT INTO users (email, password_hash) VALUES ($1, $2)
     ON CONFLICT (email) DO NOTHING RETURNING id, email`,
    [credentials.email, hash],
  );
  if (!rows[0]) return res.status(409).json({ error: 'email_taken' });
  res.status(201).json(issueToken(rows[0]));
});

authRouter.post('/login', async (req, res) => {
  const credentials = readCredentials(req.body);
  if (!credentials) return res.status(401).json({ error: 'wrong_credentials' });

  const { rows } = await pool.query(
    'SELECT id, email, password_hash FROM users WHERE email = $1',
    [credentials.email],
  );
  const user = rows[0];
  const matches = await bcrypt.compare(credentials.password, user?.password_hash ?? DUMMY_HASH);
  if (!user || !matches) return res.status(401).json({ error: 'wrong_credentials' });
  res.json(issueToken(user));
});

/** Перевіряє JWT і наявність користувача (БД могла бути очищена). */
export async function requireAuth(req, res, next) {
  try {
    const token = req.get('authorization')?.replace(/^Bearer /, '') ?? '';
    const { sub } = jwt.verify(token, JWT_SECRET, { algorithms: ['HS256'] });
    const { rowCount } = await pool.query('SELECT 1 FROM users WHERE id = $1', [sub]);
    if (!rowCount) throw new Error('user not found');
    req.userId = sub;
    next();
  } catch {
    res.status(401).json({ error: 'unauthorized' });
  }
}
