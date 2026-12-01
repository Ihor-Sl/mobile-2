import express from 'express';
import { deleteAccountHandler } from './account.js';
import { authRouter, requireAuth } from './auth.js';
import { pool } from './db.js';
import { errorHandler, notFound, requestLog } from './http.js';
import { syncHandler } from './sync.js';

export const app = express();
app.disable('x-powered-by');

app.use(requestLog);
app.use(express.json({ limit: '5mb' }));

app.get('/health', async (_req, res) => {
  await pool.query('SELECT 1');
  res.json({ status: 'ok' });
});
app.use('/auth', authRouter);
app.post('/sync', requireAuth, syncHandler);
app.delete('/account', requireAuth, deleteAccountHandler);

app.use(notFound);
app.use(errorHandler);
