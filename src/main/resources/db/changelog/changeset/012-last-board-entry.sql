-- Store a pointer, not a result copy: approvals must not change the last submission.
-- Existing entries have no reliable submission order (updated_at also records approvals).
CREATE TABLE last_board_entries (
    user_id UUID PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    board_entry_id UUID NOT NULL REFERENCES board_entries(id) ON DELETE CASCADE,
    revision INTEGER NOT NULL CHECK (revision >= 0),
    count_type VARCHAR(3) NOT NULL CHECK (count_type IN ('IMP', 'MP')),
    imp_trim_fraction DOUBLE PRECISION NOT NULL CHECK (imp_trim_fraction >= 0 AND imp_trim_fraction < 0.5),
    director_entry BOOLEAN NOT NULL
);
