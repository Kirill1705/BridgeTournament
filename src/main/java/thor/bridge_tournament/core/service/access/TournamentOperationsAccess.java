package thor.bridge_tournament.core.service.access;

import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.CurrentTournamentManager.PairRegistration;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.mapping.TournamentMapper;
import thor.bridge_tournament.core.port.output.TransactionalManager;

import java.util.UUID;
import java.util.function.Supplier;

/** Enforces tournament membership for both explicit IDs and the bot's current selection. */
public final class TournamentOperationsAccess {
    private final CurrentTournamentManager current;
    private final TransactionalManager transactions;

    public TournamentOperationsAccess(CurrentTournamentManager current, TransactionalManager transactions) {
        this.current = current;
        this.transactions = transactions;
    }

    /** Prefer a verified director assignment for this call only. Player access still uses the saved selection. */
    public <T> T withDirectorTarget(UUID actor, UUID tournamentId, Supplier<T> action) {
        if (tournamentId != null && current.getTournamentRepository().getById(tournamentId).tds().contains(actor)) {
            return current.inDirectorTournament(actor, tournamentId, action);
        }
        return action.get();
    }

    public <T> T asDirector(UUID actor, UUID tournamentId, boolean forUpdate, Supplier<T> action) {
        return asDirector(actor, tournamentId, forUpdate, PairRegistration.KEEP_SELECTION, action);
    }

    public <T> T asDirector(UUID actor, UUID tournamentId, boolean forUpdate, PairRegistration registration, Supplier<T> action) {
        return current.inDirectorTournament(actor, tournamentId, registration, () -> {
            if (forUpdate) {
                return transactions.executeTransactional(() -> {
                    lock(actor, tournamentId, Role.DIRECTOR);
                    return action.get();
                });
            }
            require(actor, tournamentId, Role.DIRECTOR);
            return action.get();
        });
    }

    public Tournament require(UUID actor, UUID tournamentId, Role role) {
        return checked(actor, tournamentId, role,
                TournamentMapper.fromDto(current.getTournamentRepository().getById(tournamentId)));
    }

    /** The caller holds a transaction until it has applied the operation. */
    public Tournament lock(UUID actor, UUID tournamentId, Role role) {
        Tournament tournament = TournamentMapper.fromDto(current.getTournamentRepository().getByIdForUpdate(tournamentId));
        current.lockSelection(actor);
        return checked(actor, tournamentId, role, tournament);
    }

    public <T> T readSelected(UUID actor, UUID tournamentId, Role role, Supplier<T> read) {
        return transactions.executeTransactional(() -> {
            current.lockSelection(actor);
            require(actor, tournamentId, role);
            return read.get();
        });
    }

    public boolean directs(UUID actor, UUID tournamentId) {
        return current.target().getTournamentIdByTd(actor).filter(tournamentId::equals).isPresent()
                && current.getTournamentRepository().getById(tournamentId).tds().contains(actor);
    }

    public boolean plays(UUID actor, UUID tournamentId) {
        return current.target().getTournamentIdByPlayer(actor).filter(tournamentId::equals).isPresent()
                && current.getTournamentRepository().getAllPlayerIds(tournamentId).contains(actor);
    }

    private Tournament checked(UUID actor, UUID id, Role role, Tournament tournament) {
        boolean director = role != Role.PLAYER && current.target().getTournamentIdByTd(actor).filter(id::equals).isPresent()
                && tournament.getTds().contains(actor);
        boolean player = role != Role.DIRECTOR && plays(actor, id);
        if (!director && !player) {
            throw new TournamentAccessException(id, role == Role.DIRECTOR
                    ? TournamentAccessException.Reason.DIRECTOR_REQUIRED : TournamentAccessException.Reason.PARTICIPANT_REQUIRED);
        }
        return tournament;
    }

    public enum Role { PLAYER, DIRECTOR, PARTICIPANT }
}
