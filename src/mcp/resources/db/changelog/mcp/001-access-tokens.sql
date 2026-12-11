--liquibase formatted sql
--changeset bridge:mcp-001-access-tokens
CREATE TABLE mcp_access_tokens (
    authorization_id TEXT PRIMARY KEY,
    token_hash BYTEA NOT NULL UNIQUE,
    client_id TEXT NOT NULL,
    principal_name TEXT NOT NULL,
    resource TEXT NOT NULL,
    scopes TEXT NOT NULL,
    issued_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ,
    telegram_username TEXT,
    revoked BOOLEAN NOT NULL
);
