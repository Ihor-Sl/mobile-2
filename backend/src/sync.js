import { inTransaction } from './db.js';
import { HttpError } from './http.js';
import { parseSyncPayload } from './validation.js';

/** Блокує рядок користувача: пристрої одного акаунта синхронізуються по черзі. */
async function lockUser(db, userId) {
  const { rowCount } = await db.query(
    'SELECT 1 FROM users WHERE id = $1 FOR NO KEY UPDATE',
    [userId],
  );
  if (!rowCount) throw new HttpError(401, 'unauthorized');
}

/** Сесії незмінні: записи з уже наявним uuid пропускаються. */
const saveSessions = (db, userId, sessions) => db.query(
  `INSERT INTO sessions (user_id, uuid, type, meditation_id, started_at, duration_sec)
   SELECT $1, uuid, type, "meditationId", "startedAt", "durationSec"
   FROM json_to_recordset($2) AS s(
     uuid UUID, type TEXT, "meditationId" TEXT, "startedAt" BIGINT, "durationSec" INTEGER)
   ON CONFLICT DO NOTHING`,
  [userId, JSON.stringify(sessions)],
);

/** Для обраного перемагає запис із більшим updated_at. */
const saveFavorites = (db, userId, favorites) => db.query(
  `INSERT INTO favorites (user_id, meditation_id, added_at, updated_at, deleted_at)
   SELECT DISTINCT ON ("meditationId")
          $1::bigint, "meditationId", "addedAt", "updatedAt", "deletedAt"
   FROM json_to_recordset($2) AS f(
     "meditationId" TEXT, "addedAt" BIGINT, "updatedAt" BIGINT, "deletedAt" BIGINT)
   ORDER BY "meditationId", "updatedAt" DESC
   ON CONFLICT (user_id, meditation_id) DO UPDATE
   SET added_at = EXCLUDED.added_at, updated_at = EXCLUDED.updated_at, deleted_at = EXCLUDED.deleted_at
   WHERE EXCLUDED.updated_at > favorites.updated_at`,
  [userId, JSON.stringify(favorites)],
);

async function loadAll(db, userId) {
  const sessions = await db.query(
    `SELECT uuid, type, meditation_id AS "meditationId", started_at AS "startedAt",
            duration_sec AS "durationSec"
     FROM sessions WHERE user_id = $1 ORDER BY started_at`,
    [userId],
  );
  const favorites = await db.query(
    `SELECT meditation_id AS "meditationId", added_at AS "addedAt",
            updated_at AS "updatedAt", deleted_at AS "deletedAt"
     FROM favorites WHERE user_id = $1`,
    [userId],
  );
  return { sessions: sessions.rows, favorites: favorites.rows };
}

/** POST /sync: зберігає зміни пристрою і повертає всі дані користувача. */
export async function syncHandler(req, res) {
  const payload = parseSyncPayload(req.body);
  if (!payload) throw new HttpError(400, 'invalid_payload');

  const result = await inTransaction(async (db) => {
    await lockUser(db, req.userId);
    if (payload.sessions.length) await saveSessions(db, req.userId, payload.sessions);
    if (payload.favorites.length) await saveFavorites(db, req.userId, payload.favorites);
    return loadAll(db, req.userId);
  });
  res.json(result);
}
