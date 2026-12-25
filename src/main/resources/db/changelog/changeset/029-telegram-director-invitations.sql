CREATE TABLE telegram_director_invitations (
    id UUID PRIMARY KEY,
    tournament_id UUID NOT NULL REFERENCES tournaments(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    telegram_id BIGINT NOT NULL CHECK (telegram_id > 0),
    UNIQUE (tournament_id, user_id)
);
