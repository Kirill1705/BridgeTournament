CREATE TABLE board_hands (
    board_id INTEGER NOT NULL REFERENCES boards(id) ON DELETE CASCADE,
    direction VARCHAR(1) NOT NULL CHECK (direction IN ('N', 'E', 'S', 'W')),
    cards VARCHAR(16) NOT NULL CHECK (cards ~ '^[AKQJT2-9]*\.[AKQJT2-9]*\.[AKQJT2-9]*\.[AKQJT2-9]*$' AND length(cards) = 16),
    PRIMARY KEY (board_id, direction)
);
