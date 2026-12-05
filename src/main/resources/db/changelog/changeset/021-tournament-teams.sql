CREATE TABLE tournament_teams (
    id UUID PRIMARY KEY,
    tournament_id UUID NOT NULL REFERENCES tournaments(id),
    name TEXT NOT NULL CHECK (char_length(btrim(name)) BETWEEN 1 AND 100),
    first_pair_id UUID NOT NULL,
    second_pair_id UUID NOT NULL,
    CHECK (first_pair_id <> second_pair_id),
    FOREIGN KEY (first_pair_id, tournament_id) REFERENCES tournament_pairs(pair_id, tournament_id) ON DELETE CASCADE,
    FOREIGN KEY (second_pair_id, tournament_id) REFERENCES tournament_pairs(pair_id, tournament_id) ON DELETE CASCADE
);

CREATE INDEX tournament_teams_first_pair_idx ON tournament_teams (tournament_id, first_pair_id);
CREATE INDEX tournament_teams_second_pair_idx ON tournament_teams (tournament_id, second_pair_id);
