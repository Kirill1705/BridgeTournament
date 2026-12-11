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
DELETE FROM movements m USING templates t
WHERE m.type = 'team_round_robin' AND m.author_id IS NULL AND m.author_label IS NULL AND m.description IS NULL
    AND m.pairs_count = 2 * t.slots AND m.rounds_count = t.round_count
    AND m.body::jsonb = t.body::jsonb;
