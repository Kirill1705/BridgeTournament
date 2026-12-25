--liquibase formatted sql
--changeset bridge:web-001-web-login
CREATE TABLE web_password_accounts (
    user_id UUID PRIMARY KEY REFERENCES users(id),
    password_hash TEXT NOT NULL
);

CREATE INDEX web_user_names_idx ON users(lower(surname), lower(name)) WHERE NOT removed;

CREATE TABLE web_sessions (
    token_hash BYTEA PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id),
    telegram_id BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_seen_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX web_sessions_user_idx ON web_sessions(user_id);
