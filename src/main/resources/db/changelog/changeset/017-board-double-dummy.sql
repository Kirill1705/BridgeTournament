CREATE TABLE board_double_dummy (
    board_id INTEGER NOT NULL REFERENCES boards(id) ON DELETE CASCADE,
    direction VARCHAR(1) NOT NULL CHECK (direction IN ('N', 'E', 'S', 'W')),
    clubs INTEGER NOT NULL CHECK (clubs BETWEEN 0 AND 13),
    diamonds INTEGER NOT NULL CHECK (diamonds BETWEEN 0 AND 13),
    hearts INTEGER NOT NULL CHECK (hearts BETWEEN 0 AND 13),
    spades INTEGER NOT NULL CHECK (spades BETWEEN 0 AND 13),
    no_trump INTEGER NOT NULL CHECK (no_trump BETWEEN 0 AND 13),
    PRIMARY KEY (board_id, direction)
);
