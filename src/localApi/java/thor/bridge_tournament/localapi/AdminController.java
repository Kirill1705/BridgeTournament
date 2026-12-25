package thor.bridge_tournament.localapi;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.domain.identity.LinkedExternalAccount;
import thor.bridge_tournament.core.exception.ResourceNotFoundException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.UserTournamentContextDto;
import thor.bridge_tournament.core.port.dto.board.BoardAnalysisRequestDto;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.DoubleDummyDto;
import thor.bridge_tournament.core.port.input.BoardAnalysisService;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.localapi.ApiModels.CreatedId;
import thor.bridge_tournament.localapi.ApiModels.MovementInput;
import thor.bridge_tournament.localapi.ApiModels.Profile;
import thor.bridge_tournament.localapi.security.ActorId;

import java.util.List;
import java.util.UUID;

import static thor.bridge_tournament.localapi.ApiPaths.*;

@RestController
@RequestMapping(ADMIN)
public class AdminController {
    private static final String IDENTITIES = "/identities";
    private static final String ANALYSIS = "/board-analysis";
    private final UserService users;
    private final UserIdentityService identities;
    private final BoardAnalysisService analysis;
    private final MovementService movements;

    public AdminController(UserService users, UserIdentityService identities, BoardAnalysisService analysis, MovementService movements) {
        this.users = users;
        this.identities = identities;
        this.analysis = analysis;
        this.movements = movements;
    }

    @GetMapping(USERS)
    public List<UserDto> users() {
        return users.getAllPlayers();
    }

    @GetMapping(USERS + BY_SURNAME)
    public List<UserDto> bySurname(@RequestParam @NotBlank String surname, @RequestParam UUID tournamentId) {
        return users.findBySurname(surname, tournamentId);
    }

    @GetMapping(USERS + BY_USERNAME)
    public List<UserDto> byUsername(@RequestParam(defaultValue = DEFAULT_PROVIDER) IdentityProvider provider,
                                   @RequestParam @NotBlank String username, @RequestParam UUID tournamentId) {
        return users.findByUsername(provider, username, tournamentId);
    }

    @PostMapping(USERS)
    @ResponseStatus(HttpStatus.CREATED)
    public CreatedId<UUID> createUser(@RequestBody @Valid Profile profile) {
        return new CreatedId<>(users.register(profile.toPort(null)));
    }

    @PutMapping(USERS + USER_ID)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateUser(@PathVariable UUID userId, @RequestBody @Valid Profile profile) {
        users.register(profile.toPort(userId));
    }

    @PostMapping(USERS + USER_ID + "/external-links")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reserveLink(@PathVariable UUID userId, @RequestBody @Valid Link input) {
        identities.linkByUsername(userId, input.provider(), input.username());
    }

    @PostMapping(IDENTITIES + "/resolve")
    public CreatedId<UUID> resolve(@RequestBody @Valid Resolution input) {
        return identities.resolve(input.identity().toPort(), input.username()).map(CreatedId::new)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Профиль внешней учётной записи не найден."));
    }

    @GetMapping(IDENTITIES)
    public List<LinkedExternalAccount> linkedAccounts(@RequestParam(defaultValue = DEFAULT_PROVIDER) IdentityProvider provider,
            @RequestParam(defaultValue = "") String afterExternalId, @RequestParam(defaultValue = "100") @Positive @Max(500) int limit) {
        return identities.listLinkedAccounts(provider, afterExternalId, limit);
    }

    @GetMapping(IDENTITIES + BY_USERNAME)
    public ExternalIdentity linkedAccount(@RequestParam(defaultValue = DEFAULT_PROVIDER) IdentityProvider provider,
                                          @RequestParam @NotBlank String username) {
        return identities.findLinkedAccount(provider, username).orElseThrow(AdminController::unlinked);
    }

    @GetMapping(USERS + USER_ID + IDENTITIES + "/{provider}")
    public ExternalIdentity linkedAccount(@PathVariable UUID userId, @PathVariable IdentityProvider provider) {
        return identities.findLinkedAccount(userId, provider).orElseThrow(AdminController::unlinked);
    }

    private static ResourceNotFoundException unlinked() {
        return new ResourceNotFoundException("Привязанная учётная запись не найдена.");
    }

    @PutMapping(IDENTITIES + PROFILE)
    public CreatedId<UUID> registerIdentity(@RequestBody @Valid IdentityProfile input) {
        return new CreatedId<>(identities.register(input.identity().toPort(), input.profile().toPort(null)));
    }

    @PostMapping(IDENTITIES + "/contexts")
    public List<IdentityContext> contexts(@RequestBody @Valid ContextQuery input) {
        return identities.getTournamentContexts(input.identities().stream().map(Identity::toPort).toList()).entrySet()
                .stream().map(entry -> new IdentityContext(entry.getKey(), entry.getValue())).toList();
    }

    @PostMapping(ANALYSIS + "/results")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void saveAnalysis(@ActorId UUID actor, @RequestBody @Valid AnalysisResult input) {
        analysis.save(input.target().toPort(actor), input.analysis());
    }

    @PostMapping(ANALYSIS + "/failures")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reportAnalysisFailure(@ActorId UUID actor, @RequestBody @Valid AnalysisFailure input) {
        analysis.reportFailure(input.target().toPort(actor), input.reason());
    }

    @PostMapping(MOVEMENTS)
    @ResponseStatus(HttpStatus.CREATED)
    public void addMovement(@RequestBody @Valid MovementInput input) {
        movements.addMovementTemplate(null, "Администратор", input.description(), input.toPort());
    }

    public record Link(@NotNull IdentityProvider provider, @NotBlank String username) {}

    public record Identity(@NotNull IdentityProvider provider, @NotBlank String externalId) {
        public ExternalIdentity toPort() {
            return new ExternalIdentity(provider, externalId);
        }
    }

    public record Resolution(@NotNull @Valid Identity identity, String username) {}

    public record IdentityProfile(@NotNull @Valid Identity identity, @NotNull @Valid Profile profile) {}

    public record ContextQuery(@NotNull List<@NotNull @Valid Identity> identities) {}

    public record IdentityContext(ExternalIdentity identity, UserTournamentContextDto context) {}

    public record AnalysisTarget(UUID tournamentId, @NotNull BoardDto board) {
        public BoardAnalysisRequestDto toPort(UUID actor) {
            return new BoardAnalysisRequestDto(tournamentId, board, actor);
        }
    }

    public record AnalysisResult(@NotNull @Valid AnalysisTarget target, @NotNull DoubleDummyDto analysis) {}

    public record AnalysisFailure(@NotNull @Valid AnalysisTarget target, @NotBlank String reason) {}
}
