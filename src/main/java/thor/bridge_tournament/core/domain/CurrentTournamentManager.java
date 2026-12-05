package thor.bridge_tournament.core.domain;

import lombok.AllArgsConstructor;
import lombok.Getter;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.exception.TournamentNotFoundException;
import thor.bridge_tournament.core.exception.TournamentSelectionChangedException;
import thor.bridge_tournament.core.mapping.TournamentMapper;
import thor.bridge_tournament.core.port.dto.tournament.TournamentChoiceDto;
import thor.bridge_tournament.core.port.output.repository.CurrentTournamentRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentRepository;
import thor.bridge_tournament.core.port.output.repository.UserRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@AllArgsConstructor
@Getter
public class CurrentTournamentManager {
    private final UserRepository userRepository;
    private final CurrentTournamentRepository currentTournamentRepository;
    private final TournamentRepository tournamentRepository;

    public Tournament getByTd(UUID userId) {
        Optional<UUID> tournamentId = currentTournamentRepository.getTournamentIdByTd(userId);
        if (tournamentId.isEmpty()) {
            throw new TournamentNotFoundException(userId, TournamentNotFoundException.Role.DIRECTOR);
        }
        return TournamentMapper.fromDto(tournamentRepository.getById(tournamentId.get()));
    }

    public Tournament getByPlayerId(UUID userId) {
        Optional<UUID> tournamentId = currentTournamentRepository.getTournamentIdByPlayer(userId);
        if (tournamentId.isEmpty()) {
            throw new TournamentNotFoundException(userId, TournamentNotFoundException.Role.PLAYER);
        }
        return TournamentMapper.fromDto(tournamentRepository.getById(tournamentId.get()));
    }

    public List<TournamentChoiceDto> getChoices(UUID userId) {
        if (userId == null) return List.of();
        Optional<UUID> playerId = currentTournamentRepository.getTournamentIdByPlayer(userId);
        Optional<UUID> directorId = currentTournamentRepository.getTournamentIdByTd(userId);
        if (playerId.isEmpty() || directorId.isEmpty() || playerId.equals(directorId)) return List.of();
        return List.of(new TournamentChoiceDto(playerId.get(), tournamentRepository.getById(playerId.get()).name(), false),
                new TournamentChoiceDto(directorId.get(), tournamentRepository.getById(directorId.get()).name(), true));
    }

    public Tournament getSelected(UUID userId, UUID tournamentId, boolean forUpdate) {
        Optional<UUID> playerId = currentTournamentRepository.getTournamentIdByPlayer(userId);
        Optional<UUID> directorId = currentTournamentRepository.getTournamentIdByTd(userId);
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
