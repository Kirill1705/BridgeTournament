LOCK TABLE users_current IN ACCESS EXCLUSIVE MODE;

UPDATE users_current
SET td = NULL
WHERE player IS NOT NULL AND td <> player;

ALTER TABLE users_current
    ADD CONSTRAINT ck_users_current_single_tournament
    CHECK (td IS NULL OR player IS NULL OR td = player);
