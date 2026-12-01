import { app } from './app.js';
import { config } from './config.js';
import { pool } from './db.js';

const SHUTDOWN_TIMEOUT_MS = 8_000;

const server = app.listen(config.port, (error) => {
  if (error) throw error;
  console.log(`API listening on port ${config.port}`);
});

/** Завершує поточні запити, закриває з'єднання з БД і лише потім зупиняє процес. */
function shutdown(signal) {
  console.log(`${signal} received, shutting down`);
  setTimeout(() => process.exit(1), SHUTDOWN_TIMEOUT_MS).unref();
  // З'єднання keep-alive закриваються, щойно на них завершиться поточний запит
  setInterval(() => server.closeIdleConnections(), 100).unref();
  server.close(async () => {
    await pool.end();
    console.log('server stopped');
    process.exit(0);
  });
}

process.once('SIGTERM', shutdown);
process.once('SIGINT', shutdown);
