--liquibase formatted sql
--changeset bridge:web-002-director-updates splitStatements:false
-- NOTIFY is delivered on commit. PostgreSQL folds identical notifications in a transaction.
-- Reuse tournament_activity for results (including drafts), roster changes and status changes.
CREATE FUNCTION web_notify_director() RETURNS TRIGGER LANGUAGE plpgsql AS $$
DECLARE
    target UUID;
    update_index BOOLEAN := FALSE;
BEGIN
    IF TG_TABLE_NAME = 'tournament_activity' THEN
        target := NEW.tournament_id;
        IF NEW.kind IN ('DIRECTOR_REGISTERED', 'DIRECTOR_REMOVED') THEN
            update_index := TRUE;
            PERFORM pg_notify('bridge_director', 'index:' || NEW.user_id);
        END IF;
    ELSIF TG_TABLE_NAME = 'tournaments' THEN
        target := NEW.id;
        update_index := TRUE;
    ELSIF TG_TABLE_NAME IN ('tournament_node_boards', 'tournament_node_entries') THEN
        SELECT tournament_id INTO target FROM tournament_nodes WHERE id = COALESCE(NEW.node_id, OLD.node_id);
    ELSIF TG_TABLE_NAME IN ('board_hands', 'board_double_dummy') THEN
        PERFORM pg_notify('bridge_director', 'desk:' || tournament_id)
        FROM tournament_boards WHERE board_id = COALESCE(NEW.board_id, OLD.board_id);
        RETURN NULL;
    ELSIF TG_TABLE_NAME = 'users' THEN
        PERFORM pg_notify('bridge_director', 'desk:' || tournament_id) FROM (
            SELECT tournament_id FROM tournament_tds WHERE td_id = NEW.id
            UNION SELECT tournament_id FROM tournament_players WHERE player_id = NEW.id
            UNION SELECT tp.tournament_id FROM tournament_pairs tp JOIN pairs p ON p.id = tp.pair_id
                  WHERE NEW.id IN (p.first_player_id, p.second_player_id)
        ) affected;
        PERFORM pg_notify('bridge_director', 'index:' || colleague.td_id)
        FROM tournament_tds mine JOIN tournament_tds colleague USING (tournament_id)
        WHERE mine.td_id = NEW.id;
        RETURN NULL;
    ELSE
        target := COALESCE(NEW.tournament_id, OLD.tournament_id);
    END IF;
    IF target IS NOT NULL THEN
        PERFORM pg_notify('bridge_director', 'desk:' || target);
        IF update_index THEN
            PERFORM pg_notify('bridge_director', 'index:' || td_id)
            FROM tournament_tds WHERE tournament_id = target;
        END IF;
    END IF;
    RETURN NULL;
END;
$$;

CREATE TRIGGER web_activity AFTER INSERT ON tournament_activity
FOR EACH ROW WHEN (NEW.kind NOT IN ('DELIVERY_SENT', 'DELIVERY_FAILED')) EXECUTE FUNCTION web_notify_director();
CREATE TRIGGER web_tournament AFTER UPDATE OF status, name, count_type, removed ON tournaments
FOR EACH ROW WHEN (OLD IS DISTINCT FROM NEW) EXECUTE FUNCTION web_notify_director();
CREATE TRIGGER web_nodes AFTER INSERT OR UPDATE OR DELETE ON tournament_nodes
FOR EACH ROW EXECUTE FUNCTION web_notify_director();
CREATE TRIGGER web_schedule AFTER INSERT OR UPDATE OR DELETE ON tournament_node_boards
FOR EACH ROW EXECUTE FUNCTION web_notify_director();
CREATE TRIGGER web_meetings AFTER UPDATE OR DELETE ON tournament_node_entries
FOR EACH ROW EXECUTE FUNCTION web_notify_director();
CREATE TRIGGER web_boards AFTER INSERT OR UPDATE OR DELETE ON tournament_boards
FOR EACH ROW EXECUTE FUNCTION web_notify_director();
CREATE TRIGGER web_hands AFTER INSERT OR UPDATE OR DELETE ON board_hands
FOR EACH ROW EXECUTE FUNCTION web_notify_director();
CREATE TRIGGER web_analysis AFTER INSERT OR UPDATE OR DELETE ON board_double_dummy
FOR EACH ROW EXECUTE FUNCTION web_notify_director();
CREATE TRIGGER web_settings AFTER INSERT OR UPDATE OR DELETE ON tournament_settings
FOR EACH ROW EXECUTE FUNCTION web_notify_director();
CREATE TRIGGER web_profile AFTER UPDATE OF surname, name, username, sport_category, removed ON users
FOR EACH ROW WHEN ((OLD.surname, OLD.name, OLD.username, OLD.sport_category, OLD.removed)
                 IS DISTINCT FROM (NEW.surname, NEW.name, NEW.username, NEW.sport_category, NEW.removed))
EXECUTE FUNCTION web_notify_director();
