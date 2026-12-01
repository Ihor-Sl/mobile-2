import { pool } from './db.js';

/** DELETE /account: сесії та обране видаляються каскадно (ON DELETE CASCADE). */
export async function deleteAccountHandler(req, res) {
  await pool.query('DELETE FROM users WHERE id = $1', [req.userId]);
  res.status(204).end();
}
