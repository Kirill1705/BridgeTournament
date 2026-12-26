package thor.bridge_tournament.core.domain;

import lombok.AllArgsConstructor;
import lombok.AccessLevel;
import lombok.Getter;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.exception.TournamentNotFoundException;
import thor.bridge_tournament.core.exception.TournamentSelectionChangedException;
import thor.bridge_tournament.core.mapping.TournamentMapper;
import thor.bridge_tournament.core.port.dto.tournament.TournamentChoiceDto;
import thor.bridge_tournament.core.port.output.TournamentTarget;
import thor.bridge_tournament.core.port.output.repository.CurrentTournamentRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentRepository;
import thor.bridge_tournament.core.port.output.repository.UserRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

@AllArgsConstructor
@Getter
public class CurrentTournamentManager {
    private final UserRepository userRepository;
    private final CurrentTournamentRepository currentTournamentRepository;
    private final TournamentRepository tournamentRepository;
    @Getter(AccessLevel.NONE)
    private final ScopedValue<TournamentTarget> explicitTarget = ScopedValue.newInstance();

    public enum PairRegistration {
        KEEP_SELECTION, SELECT_FOR_TELEGRAM_PLAYERS
    }

    public <T> T inDirectorTournament(UUID actor, UUID tournamentId, Supplier<T> action) {
        return inDirectorTournament(actor, tournamentId, PairRegistration.KEEP_SELECTION, action);
    }

    /** Limit the explicit ID to this call, including nested services. Never fall back to a bot role here. */
    public <T> T inDirectorTournament(UUID actor, UUID tournamentId, PairRegistration registration, Supplier<T> action) {
        return ScopedValue.where(explicitTarget, new DirectorTarget(actor, tournamentId, registration)).call(action::get);
    }

    public boolean selectLinkedPlayersOnRegistration() {
        return target() instanceof DirectorTarget director
                && director.registration() == PairRegistration.SELECT_FOR_TELEGRAM_PLAYERS;
    }

    public TournamentTarget target() {
        return explicitTarget.orElse(currentTournamentRepository);
    }

    public void updateBindings(Consumer<CurrentTournamentRepository> update) {
        if (!explicitTarget.isBound()) update.accept(currentTournamentRepository);
    }

    public void lockSelection(UUID actor) {
        updateBindings(bindings -> bindings.lockSelection(actor));
    }

    private record DirectorTarget(UUID actor, UUID tournamentId, PairRegistration registration) implements TournamentTarget {
        @Override
        public Optional<UUID> getTournamentIdByTd(UUID tdId) {
            return actor.equals(tdId) ? Optional.of(tournamentId) : Optional.empty();
        }

        @Override
        public Optional<UUID> getTournamentIdByPlayer(UUID playerId) {
            return Optional.empty();
        }
    }

    public Tournament getByTd(UUID userId) {
        Optional<UUID> tournamentId = target().getTournamentIdByTd(userId);
        if (tournamentId.isEmpty()) {
            throw new TournamentNotFoundException(userId, TournamentNotFoundException.Role.DIRECTOR);
        }
        return TournamentMapper.fromDto(tournamentRepository.getById(tournamentId.get()));
    }

    public Tournament getByPlayerId(UUID userId) {
        Optional<UUID> tournamentId = target().getTournamentIdByPlayer(userId);
        if (tournamentId.isEmpty()) {
            throw new TournamentNotFoundException(userId, TournamentNotFoundException.Role.PLAYER);
        }
        return TournamentMapper.fromDto(tournamentRepository.getById(tournamentId.get()));
    }

    public List<TournamentChoiceDto> getChoices(UUID userId) {
        // A user can only have one selected tournament across both roles.
        return List.of();
    }

    public Tournament getSelected(UUID userId, UUID tournamentId, boolean forUpdate) {
        Optional<UUID> playerId = target().getTournamentIdByPlayer(userId);
        Optional<UUID> directorId = target().getTournamentIdByTd(userId);
        boolean player = playerId.filter(tournamentId::equals).isPresent();
        boolean director = directorId.filter(tournamentId::equals).isPresent();
        if (!player && !director) {
            UUID current = playerId.or(() -> directorId).orElseThrow(() -> new TournamentNotFoundException(userId));
            throw new TournamentSelectionChangedException(tournamentId, current);
        }
        Tournament tournament = TournamentMapper.fromDto(forUpdate ? tournamentRepository.getByIdForUpdate(tournamentId)
                : tournamentRepository.getById(tournamentId));
        if (!(director && tournament.getTds().contains(userId))
                && !(player && tournamentRepository.getAllPlayerIds(tournamentId).contains(userId))) {
            throw new TournamentAccessException(tournamentId, TournamentAccessException.Reason.PARTICIPANT_REQUIRED);
        }
        return tournament;
    }
}
