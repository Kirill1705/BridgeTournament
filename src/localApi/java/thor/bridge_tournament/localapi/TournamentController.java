package thor.bridge_tournament.localapi;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.HttpStatus;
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
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.tournament.CurrentTournamentsDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentEntryContextDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentPlayers;
import thor.bridge_tournament.core.port.dto.tournament.TournamentSummaryDto;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.localapi.ApiModels.CreatedId;
import thor.bridge_tournament.localapi.ApiModels.Profile;
import thor.bridge_tournament.localapi.security.ActorId;

import java.util.List;
import java.util.UUID;

import static thor.bridge_tournament.localapi.ApiPaths.*;

@RestController
@RequestMapping(TOURNAMENTS)
public class TournamentController {
    private static final String REGISTRATIONS = TOURNAMENT_ID + "/registrations";
    private final TournamentService tournaments;

    public TournamentController(TournamentService tournaments) {
        this.tournaments = tournaments;
    }

    @GetMapping
    public List<TournamentSummaryDto> recent() {
        return tournaments.getRecentTournaments();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public void create(@ActorId UUID actor, @RequestBody @Valid TournamentInput input) {
        tournaments.createTournament(actor, input.countType(), input.name());
    }

    @GetMapping(CURRENT)
    public CurrentTournamentsDto current(@ActorId UUID actor) {
        return tournaments.getCurrentTournaments(actor);
    }

    @GetMapping(TOURNAMENT_ID + "/registration-players")
    public TournamentPlayers registrationPlayers(@PathVariable UUID tournamentId) {
        return tournaments.getRegistrationPlayers(tournamentId);
    }

    @PostMapping(REGISTRATIONS)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void join(@ActorId UUID actor, @PathVariable UUID tournamentId, @RequestBody Registration input) {
        tournaments.joinTournament(tournamentId, actor, input.partnerId());
    }

    @PostMapping(REGISTRATIONS + "/with-new-partner")
    @ResponseStatus(HttpStatus.CREATED)
    public CreatedId<UUID> joinWithNewPartner(@ActorId UUID actor, @PathVariable UUID tournamentId,
                                             @RequestBody @Valid Profile partner) {
        return new CreatedId<>(tournaments.registerPartnerAndJoin(tournamentId, actor, partner.toPort(null)));
    }

    @DeleteMapping(CURRENT + PLAYER)
    public List<UserDto> leave(@ActorId UUID actor) {
        return tournaments.leaveTournament(actor);
    }

    @PutMapping(TOURNAMENT_ID + PLAYER + BINDING)
    public BindingChange restorePlayer(@ActorId UUID actor, @PathVariable UUID tournamentId) {
        return new BindingChange(tournaments.restorePlayerBinding(tournamentId, actor));
    }

    @DeleteMapping(CURRENT + PLAYER + BINDING)
    public BindingChange detachPlayer(@ActorId UUID actor, @RequestParam UUID tournamentId) {
        return new BindingChange(tournaments.detachPlayer(actor, tournamentId));
    }

    @DeleteMapping(CURRENT + DIRECTOR + BINDING)
    public BindingChange detachDirector(@ActorId UUID actor, @RequestParam UUID tournamentId) {
        return new BindingChange(tournaments.detachDirector(actor, tournamentId));
    }

    @GetMapping(CURRENT + PLAYER + "/entry-context")
    public TournamentEntryContextDto entryContext(@ActorId UUID actor, @RequestParam(defaultValue = "false") boolean outsideMovement) {
        return outsideMovement ? tournaments.getOutsideMovementEntryContext(actor) : tournaments.getBoardEntryContext(actor);
    }

    public record BindingChange(boolean changed) {}

    public record TournamentInput(@NotBlank String name, @NotNull @Pattern(regexp = "IMP|MP") String countType) {}

    public record Registration(UUID partnerId) {}
}
