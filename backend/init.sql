-- Схема БД. PostgreSQL виконує цей файл один раз, при створенні порожнього тому.

CREATE TABLE users (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    email         TEXT        NOT NULL UNIQUE,
    password_hash TEXT        NOT NULL,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Сесія незмінна: uuid генерує пристрій, тому повторна відправка не створює дублікатів.
CREATE TABLE sessions (
    user_id       BIGINT  NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    uuid          UUID    NOT NULL,
    type          TEXT    NOT NULL CHECK (type IN ('GUIDED', 'TIMER')),
    meditation_id TEXT,
    started_at    BIGINT  NOT NULL,
    duration_sec  INTEGER NOT NULL CHECK (duration_sec > 0),
    PRIMARY KEY (user_id, uuid),
    CHECK ((type = 'TIMER') = (meditation_id IS NULL))
);

-- Вибірка всіх сесій користувача в хронологічному порядку.
CREATE INDEX sessions_user_started_idx ON sessions (user_id, started_at);

-- deleted_at зберігає факт видалення, щоб він дійшов до інших пристроїв.
CREATE TABLE favorites (
    user_id       BIGINT NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    meditation_id TEXT   NOT NULL,
    added_at      BIGINT NOT NULL,
    updated_at    BIGINT NOT NULL,
    deleted_at    BIGINT,
    PRIMARY KEY (user_id, meditation_id)
);
