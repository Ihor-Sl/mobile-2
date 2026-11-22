import { inTransaction } from './db.js';

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
const isTime = (v) => Number.isSafeInteger(v) && v >= 0;
const isId = (v) => typeof v === 'string' && v.length > 0 && v.length <= 100;

const isValidSession = (s) =>
  UUID.test(s?.uuid) &&
  isTime(s.startedAt) &&
  Number.isInteger(s.durationSec) && s.durationSec > 0 && s.durationSec <= 86_400 &&
  ((s.type === 'TIMER' && s.meditationId == null) || (s.type === 'GUIDED' && isId(s.meditationId)));

const isValidFavorite = (f) =>
  isId(f?.meditationId) && isTime(f.addedAt) && isTime(f.updatedAt) &&
  (f.deletedAt == null || isTime(f.deletedAt));

/**
 * POST /sync: зберігає зміни пристрою і повертає всі дані користувача.
 * Сесії лише додаються, а для обраного перемагає запис із більшим updated_at.
 */
export async function syncHandler(req, res) {
  const { sessions = [], favorites = [] } = req.body ?? {};
  if (!Array.isArray(sessions) || !sessions.every(isValidSession) ||
      !Array.isArray(favorites) || !favorites.every(isValidFavorite)) {
    return res.status(400).json({ error: 'invalid_payload' });
  }

  const result = await inTransaction(async (db) => {
    for (const s of sessions) {
      await db.query(
        `INSERT INTO sessions (user_id, uuid, type, meditation_id, started_at, duration_sec)
         VALUES ($1, $2, $3, $4, $5, $6) ON CONFLICT DO NOTHING`,
        [req.userId, s.uuid, s.type, s.meditationId ?? null, s.startedAt, s.durationSec],
      );
    }
    for (const f of favorites) {
      await db.query(
        `INSERT INTO favorites (user_id, meditation_id, added_at, updated_at, deleted_at)
         VALUES ($1, $2, $3, $4, $5)
         ON CONFLICT (user_id, meditation_id) DO UPDATE
         SET added_at = EXCLUDED.added_at, updated_at = EXCLUDED.updated_at, deleted_at = EXCLUDED.deleted_at
         WHERE EXCLUDED.updated_at > favorites.updated_at`,
        [req.userId, f.meditationId, f.addedAt, f.updatedAt, f.deletedAt ?? null],
      );
    }
    const allSessions = await db.query(
      `SELECT uuid, type, meditation_id AS "meditationId", started_at AS "startedAt",
              duration_sec AS "durationSec"
       FROM sessions WHERE user_id = $1 ORDER BY started_at`,
      [req.userId],
    );
    const allFavorites = await db.query(
      `SELECT meditation_id AS "meditationId", added_at AS "addedAt",
              updated_at AS "updatedAt", deleted_at AS "deletedAt"
       FROM favorites WHERE user_id = $1`,
      [req.userId],
    );
    return { sessions: allSessions.rows, favorites: allFavorites.rows };
  });
  res.json(result);
}
