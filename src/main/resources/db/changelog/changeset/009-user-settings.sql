CREATE TABLE user_settings (
    user_id UUID NOT NULL REFERENCES users(id),
    setting_key VARCHAR(100) NOT NULL,
    value JSONB NOT NULL CHECK (value <> 'null'::jsonb),
    PRIMARY KEY (user_id, setting_key)
);
