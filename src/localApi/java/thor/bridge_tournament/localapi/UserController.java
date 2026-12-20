package thor.bridge_tournament.localapi;

import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.core.service.access.TournamentOperationsAccess;
import thor.bridge_tournament.core.service.access.TournamentOperationsAccess.Role;
import thor.bridge_tournament.localapi.security.ActorId;

import java.util.List;
import java.util.UUID;

import static thor.bridge_tournament.localapi.ApiPaths.BY_SURNAME;
import static thor.bridge_tournament.localapi.ApiPaths.BY_USERNAME;
import static thor.bridge_tournament.localapi.ApiPaths.DEFAULT_PROVIDER;
import static thor.bridge_tournament.localapi.ApiPaths.ROOT;
import static thor.bridge_tournament.localapi.ApiPaths.USERS;

@RestController
@RequestMapping(ROOT + USERS)
public class UserController {
    private final UserService users;
    private final TournamentOperationsAccess access;

    public UserController(UserService users, TournamentOperationsAccess access) {
        this.users = users;
        this.access = access;
    }

    @GetMapping(BY_SURNAME)
    public List<UserDto> bySurname(@ActorId UUID actor, @RequestParam @NotBlank String surname,
                                   @RequestParam(required = false) UUID tournamentId) {
        if (tournamentId != null) access.require(actor, tournamentId, Role.PARTICIPANT);
        return users.findBySurname(surname, tournamentId);
    }

    @GetMapping(BY_USERNAME)
    public List<UserDto> byUsername(@ActorId UUID actor, @RequestParam(defaultValue = DEFAULT_PROVIDER) IdentityProvider provider,
                                    @RequestParam @NotBlank String username, @RequestParam(required = false) UUID tournamentId) {
        if (tournamentId != null) access.require(actor, tournamentId, Role.PARTICIPANT);
        return users.findByUsername(provider, username, tournamentId);
    }
}
