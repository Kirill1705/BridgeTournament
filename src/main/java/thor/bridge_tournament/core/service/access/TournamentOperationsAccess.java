package thor.bridge_tournament.core.service.access;

import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.mapping.TournamentMapper;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.CurrentTournamentRepository;

import java.util.UUID;
import java.util.function.Supplier;

/** Keeps operations which use the bot's current tournament scoped to the requested tournament. */
public final class TournamentOperationsAccess {
    private final CurrentTournamentManager current;
    private final TransactionalManager transactions;

    public TournamentOperationsAccess(CurrentTournamentManager current, TransactionalManager transactions) {
        this.current = current;
        this.transactions = transactions;
    }

    public Tournament require(UUID actor, UUID tournamentId, Role role) {
        return checked(actor, tournamentId, role,
                TournamentMapper.fromDto(current.getTournamentRepository().getById(tournamentId)));
    }

    /** The caller holds a transaction until it has applied the operation. */
    public Tournament lock(UUID actor, UUID tournamentId, Role role) {
        Tournament tournament = TournamentMapper.fromDto(current.getTournamentRepository().getByIdForUpdate(tournamentId));
        current.getCurrentTournamentRepository().lockSelection(actor);
        return checked(actor, tournamentId, role, tournament);
    }

    public <T> T readSelected(UUID actor, UUID tournamentId, Role role, Supplier<T> read) {
        return transactions.executeTransactional(() -> {
            current.getCurrentTournamentRepository().lockSelection(actor);
            require(actor, tournamentId, role);
            return read.get();
        });
    }

    public boolean directs(UUID actor, UUID tournamentId) {
        return current.getCurrentTournamentRepository().getTournamentIdByTd(actor).filter(tournamentId::equals).isPresent()
                && current.getTournamentRepository().getById(tournamentId).tds().contains(actor);
    }

    public boolean plays(UUID actor, UUID tournamentId) {
        return current.getCurrentTournamentRepository().getTournamentIdByPlayer(actor).filter(tournamentId::equals).isPresent()
                && current.getTournamentRepository().getAllPlayerIds(tournamentId).contains(actor);
    }

    private Tournament checked(UUID actor, UUID id, Role role, Tournament tournament) {
        CurrentTournamentRepository selected = current.getCurrentTournamentRepository();
        boolean director = role != Role.PLAYER && selected.getTournamentIdByTd(actor).filter(id::equals).isPresent()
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
