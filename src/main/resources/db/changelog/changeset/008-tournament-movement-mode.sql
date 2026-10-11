ALTER TABLE tournaments ADD COLUMN with_movement BOOLEAN NOT NULL DEFAULT FALSE;

-- Existing tournaments were created with a movement and keep that mode.
UPDATE tournaments SET with_movement = TRUE;

ALTER TABLE tournaments ALTER COLUMN boards DROP NOT NULL;
ALTER TABLE tournaments ADD CONSTRAINT ck_tournament_movement_boards
    CHECK (NOT with_movement OR boards IS NOT NULL);
