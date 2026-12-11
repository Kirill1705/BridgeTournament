CREATE TABLE telegram_private_contacts (
    telegram_id BIGINT PRIMARY KEY CHECK (telegram_id > 0),
    username VARCHAR(32) UNIQUE
);

CREATE TABLE telegram_account_changes (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL UNIQUE REFERENCES users(id),
    previous_telegram_id BIGINT NOT NULL CHECK (previous_telegram_id > 0),
    source_label TEXT NOT NULL,
    target_username VARCHAR(32) NOT NULL,
    notified_telegram_id BIGINT CHECK (notified_telegram_id > 0),
    expires_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX telegram_account_changes_waiting_idx
    ON telegram_account_changes (target_username) WHERE notified_telegram_id IS NULL;
