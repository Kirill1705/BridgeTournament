package thor.bridge_tournament.localapi;

import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.input.UserService;

import java.util.List;

import static thor.bridge_tournament.localapi.ApiPaths.BY_SURNAME;
import static thor.bridge_tournament.localapi.ApiPaths.BY_USERNAME;
import static thor.bridge_tournament.localapi.ApiPaths.ROOT;
import static thor.bridge_tournament.localapi.ApiPaths.USERS;

@RestController
@RequestMapping(ROOT + USERS)
public class UserController {
    private final UserService users;

    public UserController(UserService users) {
        this.users = users;
    }

    @GetMapping(BY_SURNAME)
    public List<UserDto> bySurname(@RequestParam @NotBlank String surname) {
        return users.findBySurname(surname);
    }

    @GetMapping(BY_USERNAME)
    public List<UserDto> byUsername(@RequestParam(defaultValue = "TELEGRAM") IdentityProvider provider,
                                   @RequestParam @NotBlank String username) {
        return users.findByUsername(provider, username);
    }
}
