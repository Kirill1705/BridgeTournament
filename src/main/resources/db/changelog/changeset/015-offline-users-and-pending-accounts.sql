ALTER TABLE users ALTER COLUMN registration_provider DROP NOT NULL;
ALTER TABLE users ALTER COLUMN registration_provider DROP DEFAULT;

CREATE TABLE pending_external_accounts (
    provider VARCHAR(32) NOT NULL,
    username VARCHAR(255) NOT NULL,
    user_id UUID NOT NULL REFERENCES users(id),
    PRIMARY KEY (provider, username),
    UNIQUE (provider, user_id),
    CHECK (username = lower(btrim(username)) AND username <> '' AND username NOT LIKE '@%')
);
