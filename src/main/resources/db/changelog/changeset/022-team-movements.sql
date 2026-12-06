ALTER TABLE tournaments ADD COLUMN team_movement BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE tournaments ADD CONSTRAINT tournament_team_movement_requires_movement
    CHECK (NOT team_movement OR with_movement);

-- Preload every nonempty round-robin prefix for 2–20 team slots.
-- Slot n-1 is fixed; the remaining slots rotate. Odd fields leave the last slot vacant.
WITH team_tables AS (
    SELECT slots, round_index, home,
           CASE WHEN home = slots - 1 THEN round_index
                WHEN home = round_index THEN slots - 1
                ELSE (2 * round_index - home + 2 * (slots - 1)) % (slots - 1)
           END AS away
    FROM generate_series(2, 20, 2) AS sizes(slots)
    CROSS JOIN LATERAL generate_series(0, slots - 2) AS rounds(round_index)
    CROSS JOIN LATERAL generate_series(0, slots - 1) AS tables(home)
), templates AS (
    SELECT slots, round_count,
           jsonb_agg(jsonb_build_array(2 * home + 1, 2 * away + 2, round_index + 1)
                     ORDER BY round_index, home)::text AS body
    FROM team_tables
    CROSS JOIN LATERAL generate_series(round_index + 1, slots - 1) AS prefixes(round_count)
    GROUP BY slots, round_count
)
INSERT INTO movements (id, type, pairs_count, rounds_count, body)
SELECT gen_random_uuid(), 'team_round_robin', 2 * slots, round_count, body
FROM templates;
