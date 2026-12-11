ALTER TABLE tournament_nodes ADD COLUMN team_movement BOOLEAN NOT NULL DEFAULT FALSE;

UPDATE tournament_nodes node SET team_movement = TRUE
FROM tournaments t
WHERE t.id = node.tournament_id AND t.team_movement AND node.round > 0;

CREATE INDEX tournament_nodes_by_tournament ON tournament_nodes (tournament_id, round);
