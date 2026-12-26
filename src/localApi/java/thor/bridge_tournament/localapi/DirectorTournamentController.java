package thor.bridge_tournament.localapi;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentPlayers;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.TournamentService.PairRegistrationResult;
import thor.bridge_tournament.core.port.input.TournamentService.PlayerRemoval;
import thor.bridge_tournament.localapi.ApiModels.Profile;
import thor.bridge_tournament.localapi.security.ActorId;

import java.util.List;
import java.util.UUID;

import static thor.bridge_tournament.localapi.ApiPaths.*;

@RestController
@RequestMapping(DIRECTOR_TOURNAMENT)
public class DirectorTournamentController {
    private final TournamentService tournaments;

    public DirectorTournamentController(TournamentService tournaments) {
        this.tournaments = tournaments;
    }

    @GetMapping(DIRECTORS)
    public List<UserDto> directors(@ActorId UUID actor) {
        return tournaments.getTds(actor);
    }

    @PostMapping(DIRECTORS)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void addDirector(@ActorId UUID actor, @RequestBody @Valid DirectorInput input) {
        if (Boolean.TRUE.equals(input.invite())) tournaments.inviteTournamentDirector(actor, input.userId());
        else tournaments.addTournamentDirector(actor, input.userId());
    }

    @GetMapping(PLAYERS)
    public TournamentPlayers players(@ActorId UUID actor) {
        return tournaments.getAllPlayers(actor);
    }

    @PostMapping(PLAYERS)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void addPlayer(@ActorId UUID actor, @RequestBody @Valid Participant input) {
        tournaments.addPlayer(actor, input.userId());
    }

    @PostMapping("/pairs")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void addPair(@ActorId UUID actor, @RequestBody @Valid PairInput input) {
        tournaments.addPair(actor, input.firstPlayerId(), input.secondPlayerId());
    }

    @PostMapping("/pairs/with-registration")
    public ResponseEntity<PairRegistrationResult> addPairWithRegistration(@ActorId UUID actor, @RequestBody @Valid PairRegistration input) {
        PairRegistrationResult result = tournaments.addPairWithRegistration(actor, input.tournamentId(),
                input.first().toPort(), input.second().toPort());
        return result.alreadyRegistered() ? ResponseEntity.ok(result) : ResponseEntity.status(HttpStatus.CREATED).build();
    }

    @GetMapping(PLAYERS + PLAYER_ID + "/removal")
    public PlayerRemoval removal(@ActorId UUID actor, @PathVariable UUID playerId) {
        return tournaments.previewPlayerRemoval(actor, playerId);
    }

    @DeleteMapping(PLAYERS + PLAYER_ID)
    public List<UserDto> removePlayer(@ActorId UUID actor, @PathVariable UUID playerId,
                                      @RequestBody(required = false) PlayerRemoval confirmation) {
        PlayerRemoval removal = tournaments.previewPlayerRemoval(actor, playerId);
        if (confirmation != null || !removal.unplayed().isEmpty()) {
            ApiErrors.requireConfirmation("player-removal-required", "Подтвердите удаление участника и назначений пары.",
                    removal, confirmation);
        }
        return tournaments.removePlayer(actor, removal);
    }

    @PutMapping(PLAYERS + PLAYER_ID + "/replacement")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void replacePlayer(@ActorId UUID actor, @PathVariable UUID playerId, @RequestBody @Valid Participant input) {
        tournaments.changePlayer(actor, playerId, input.userId());
    }

    @GetMapping("/start-options")
    public TournamentPlayers startOptions(@ActorId UUID actor) {
        return tournaments.getStartOptions(actor);
    }

    @PostMapping("/start")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void start(@ActorId UUID actor, @RequestParam(required = false) UUID tournamentId) {
        tournaments.startTournament(actor, tournamentId);
    }

    @PostMapping("/cancel-start")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancelStart(@ActorId UUID actor) {
        tournaments.cancelTournamentStart(actor);
    }

    @PostMapping("/publish-results")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void publish(@ActorId UUID actor) {
        tournaments.setPreliminaryResultsStatus(actor);
    }

    @PostMapping("/finish")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void finish(@ActorId UUID actor) {
        tournaments.finishTournament(actor);
    }

    @PostMapping(BOARDS)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void addBoard(@ActorId UUID actor, @RequestBody @Valid BoardId input) {
        tournaments.addBoardToTournament(input.boardId(), actor);
    }

    public record DirectorInput(@NotNull UUID userId, Boolean invite) {}
    public record Participant(@NotNull UUID userId) {}

    public record PairInput(@NotNull UUID firstPlayerId, @NotNull UUID secondPlayerId) {}

    public record PairRegistration(@NotNull UUID tournamentId, @NotNull @Valid PairMember first, @NotNull @Valid PairMember second) {}

    public record PairMember(UUID playerId, @Valid Profile profile) {
        public UserDto toPort() {
            if ((playerId == null) == (profile == null)) {
                throw new DomainValidationException("Для каждого игрока укажите либо playerId, либо новый профиль.");
            }
            return profile == null ? new UserDto(playerId, null, null, null, null) : profile.toPort(null);
        }
    }

    public record BoardId(@NotNull @Positive Integer boardId) {}
}
