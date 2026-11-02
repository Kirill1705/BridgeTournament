ALTER TABLE users ADD COLUMN externally_available BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE users ADD COLUMN scope_tournament_id UUID REFERENCES tournaments(id);

ALTER TABLE users ADD CONSTRAINT ck_users_tournament_scope CHECK (
    externally_available = (scope_tournament_id IS NULL)
);

CREATE INDEX users_scope_tournament_id_idx ON users(scope_tournament_id)
    WHERE scope_tournament_id IS NOT NULL;
