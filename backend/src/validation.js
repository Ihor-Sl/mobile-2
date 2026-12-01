const EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
// PostgreSQL не зберігає символ NUL у полях TEXT.
const CONTROL = /[\u0000-\u001f\u007f]/;

const MAX_DURATION_SEC = 86_400;

const isTime = (v) => Number.isSafeInteger(v) && v >= 0;
const isId = (v) => typeof v === 'string' && v.length > 0 && v.length <= 100 && !CONTROL.test(v);
const isUuid = (v) => typeof v === 'string' && UUID.test(v);

const isValidSession = (s) =>
  isUuid(s?.uuid) &&
  isTime(s.startedAt) &&
  Number.isInteger(s.durationSec) && s.durationSec > 0 && s.durationSec <= MAX_DURATION_SEC &&
  ((s.type === 'TIMER' && s.meditationId == null) || (s.type === 'GUIDED' && isId(s.meditationId)));

const isValidFavorite = (f) =>
  isId(f?.meditationId) && isTime(f.addedAt) && isTime(f.updatedAt) &&
  (f.deletedAt == null || isTime(f.deletedAt));

/** Повертає email у нижньому регістрі та пароль або null, якщо формат некоректний. */
export function parseCredentials(body) {
  const email = typeof body?.email === 'string' ? body.email.trim().toLowerCase() : '';
  const password = typeof body?.password === 'string' ? body.password : '';
  // bcrypt враховує лише перші 72 байти пароля.
  const valid = EMAIL.test(email) && email.length <= 254 && !CONTROL.test(email) &&
    password.length >= 8 && Buffer.byteLength(password) <= 72;
  return valid ? { email, password } : null;
}

/** Повертає зміни пристрою або null, якщо хоча б один запис некоректний. */
export function parseSyncPayload(body) {
  const { sessions = [], favorites = [] } = body ?? {};
  const valid = Array.isArray(sessions) && sessions.every(isValidSession) &&
    Array.isArray(favorites) && favorites.every(isValidFavorite);
  return valid ? { sessions, favorites } : null;
}
