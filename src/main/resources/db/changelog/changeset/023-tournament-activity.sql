--liquibase formatted sql
--changeset bridge:023-tournament-activity splitStatements:false
CREATE TABLE tournament_activity (
    id BIGSERIAL PRIMARY KEY,
    tournament_id UUID NOT NULL,
    happened_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    kind TEXT NOT NULL,
    board_number INTEGER,
    entry_id UUID,
    user_id UUID,
    detail TEXT,
    transaction_id BIGINT NOT NULL DEFAULT txid_current()
);
CREATE INDEX tournament_activity_tournament_idx ON tournament_activity (tournament_id, id DESC);
CREATE INDEX tournament_activity_transaction_idx ON tournament_activity (tournament_id, transaction_id)
    WHERE kind IN ('DIRECTOR_REGISTERED', 'DIRECTOR_REMOVED');

CREATE OR REPLACE FUNCTION record_tournament_status_activity() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        INSERT INTO tournament_activity(tournament_id, kind, user_id, detail)
        VALUES (NEW.id, 'TOURNAMENT_CREATED', NEW.owner_id, NEW.status);
    ELSIF NEW.status IS DISTINCT FROM OLD.status THEN
        INSERT INTO tournament_activity(tournament_id, kind, detail)
        VALUES (NEW.id, 'TOURNAMENT_STATUS_CHANGED', OLD.status || ' → ' || NEW.status);
    END IF;
    RETURN NULL;
END;
$$;

CREATE TRIGGER tournament_status_activity
AFTER INSERT OR UPDATE OF status ON tournaments
FOR EACH ROW EXECUTE FUNCTION record_tournament_status_activity();

CREATE OR REPLACE FUNCTION record_tournament_roster_activity() RETURNS TRIGGER LANGUAGE plpgsql AS $$
DECLARE
    row_data JSONB;
    event_kind TEXT;
BEGIN
    IF TG_OP = 'DELETE' THEN row_data := to_jsonb(OLD);
    ELSE row_data := to_jsonb(NEW);
    END IF;
    event_kind := CASE TG_TABLE_NAME
        WHEN 'tournament_teams' THEN 'TEAM'
        WHEN 'tournament_pairs' THEN 'PAIR'
        WHEN 'tournament_tds' THEN 'DIRECTOR'
        ELSE 'PLAYER'
    END || CASE TG_OP WHEN 'INSERT' THEN '_REGISTERED' ELSE '_REMOVED' END;
    -- JPA replaces the whole director collection during some status updates.
    IF TG_TABLE_NAME = 'tournament_tds' THEN
        DELETE FROM tournament_activity
        WHERE tournament_id = (row_data ->> 'tournament_id')::uuid AND transaction_id = txid_current()
          AND user_id = (row_data ->> 'td_id')::uuid
          AND kind = CASE TG_OP WHEN 'INSERT' THEN 'DIRECTOR_REMOVED' ELSE 'DIRECTOR_REGISTERED' END;
        IF FOUND THEN RETURN NULL; END IF;
    END IF;
    INSERT INTO tournament_activity(tournament_id, kind, user_id, detail)
    VALUES ((row_data ->> 'tournament_id')::uuid, event_kind,
            COALESCE(row_data ->> 'player_id', row_data ->> 'td_id')::uuid,
            COALESCE(row_data ->> 'pair_id', row_data ->> 'name'));
    RETURN NULL;
END;
$$;

CREATE TRIGGER tournament_team_activity
AFTER INSERT OR DELETE ON tournament_teams
FOR EACH ROW EXECUTE FUNCTION record_tournament_roster_activity();
CREATE TRIGGER tournament_pair_activity
AFTER INSERT OR DELETE ON tournament_pairs
FOR EACH ROW EXECUTE FUNCTION record_tournament_roster_activity();
CREATE TRIGGER tournament_player_activity
AFTER INSERT OR DELETE ON tournament_players
FOR EACH ROW EXECUTE FUNCTION record_tournament_roster_activity();
CREATE TRIGGER tournament_director_activity
AFTER INSERT OR DELETE ON tournament_tds
FOR EACH ROW EXECUTE FUNCTION record_tournament_roster_activity();

CREATE OR REPLACE FUNCTION record_tournament_replacement_activity() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF TG_TABLE_NAME = 'pairs' THEN
        INSERT INTO tournament_activity(tournament_id, kind, user_id, detail)
        SELECT tp.tournament_id, 'PLAYER_REPLACED',
               CASE WHEN OLD.first_player_id IS DISTINCT FROM NEW.first_player_id
                    THEN NEW.first_player_id ELSE NEW.second_player_id END, NEW.id::text
        FROM tournament_pairs tp WHERE tp.pair_id = NEW.id;
    ELSE
        INSERT INTO tournament_activity(tournament_id, kind, user_id, detail)
        VALUES (NEW.tournament_id, 'PLAYER_REPLACED', NEW.player_id, OLD.player_id::text);
    END IF;
    RETURN NULL;
END;
$$;

CREATE TRIGGER tournament_pair_replaced_activity
AFTER UPDATE OF first_player_id, second_player_id ON pairs
FOR EACH ROW WHEN (OLD.first_player_id IS DISTINCT FROM NEW.first_player_id
                   OR OLD.second_player_id IS DISTINCT FROM NEW.second_player_id)
EXECUTE FUNCTION record_tournament_replacement_activity();
CREATE TRIGGER tournament_player_replaced_activity
AFTER UPDATE OF player_id ON tournament_players
FOR EACH ROW WHEN (OLD.player_id IS DISTINCT FROM NEW.player_id)
EXECUTE FUNCTION record_tournament_replacement_activity();

CREATE OR REPLACE FUNCTION record_tournament_entry_activity() RETURNS TRIGGER LANGUAGE plpgsql AS $$
DECLARE
    event_kind TEXT;
    event_user UUID;
BEGIN
    IF TG_OP = 'INSERT' THEN
        event_kind := 'RESULT_ENTERED';
        event_user := NEW.writer_id;
    ELSIF NEW.removed AND NOT OLD.removed THEN
        event_kind := 'RESULT_REMOVED';
    ELSIF NEW.status = 'APPROVED' AND OLD.status <> NEW.status AND OLD.revision = NEW.revision THEN
        event_kind := 'RESULT_CONFIRMED';
    ELSIF OLD.revision <> NEW.revision THEN
        event_kind := 'RESULT_CHANGED';
        event_user := NEW.writer_id;
    ELSE
        RETURN NULL;
    END IF;
    INSERT INTO tournament_activity(tournament_id, kind, board_number, entry_id, user_id, detail)
    SELECT DISTINCT n.tournament_id, event_kind, b.number, NEW.id, event_user, NEW.status || ' / ' || NEW.revision
    FROM tournament_node_entries ne
    JOIN tournament_nodes n ON n.id = ne.node_id
    JOIN boards b ON b.id = NEW.board_id
    WHERE ne.board_entry_id = NEW.id;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER tournament_entry_activity
AFTER INSERT OR UPDATE ON board_entries
DEFERRABLE INITIALLY DEFERRED
FOR EACH ROW EXECUTE FUNCTION record_tournament_entry_activity();
