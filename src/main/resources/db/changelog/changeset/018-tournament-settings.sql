CREATE TABLE tournament_settings (
    tournament_id UUID NOT NULL REFERENCES tournaments(id) ON DELETE CASCADE,
    setting_key VARCHAR(100) NOT NULL,
    value JSONB NOT NULL CHECK (value <> 'null'::jsonb),
    PRIMARY KEY (tournament_id, setting_key)
);
