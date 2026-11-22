import express from 'express';
import { authRouter, requireAuth } from './auth.js';
import { pool } from './db.js';
import { syncHandler } from './sync.js';

const app = express();
app.use(express.json({ limit: '5mb' }));

app.get('/health', async (_req, res) => {
  await pool.query('SELECT 1');
  res.json({ status: 'ok' });
});
app.use('/auth', authRouter);
app.post('/sync', requireAuth, syncHandler);

app.use((_req, res) => res.status(404).json({ error: 'not_found' }));
app.use((err, _req, res, _next) => {
  const status = err.status >= 400 && err.status < 500 ? err.status : 500;
  if (status === 500) console.error(err);
  res.status(status).json({ error: status === 500 ? 'server_error' : 'bad_request' });
});

const port = Number(process.env.PORT ?? 3000);
app.listen(port, () => console.log(`API listening on port ${port}`));
