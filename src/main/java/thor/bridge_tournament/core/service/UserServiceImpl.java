package thor.bridge_tournament.core.service;

import lombok.AllArgsConstructor;
import thor.bridge_tournament.core.domain.player.User;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.mapping.UserMapper;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.core.port.output.repository.UserRepository;

import java.util.List;
import java.util.UUID;

@AllArgsConstructor
public class UserServiceImpl implements UserService {
    private final UserRepository userRepository;

    @Override
    public UUID register(UserDto userDto) {
        if (userDto.id() != null) {
            UserDto existing = userRepository.getById(userDto.id());
            userDto = new UserDto(userDto.id(), userDto.username(), userDto.name(), userDto.surname(), userDto.sportCategory(),
                    existing.externallyAvailable(), existing.scopeTournamentId());
        }
        User user = UserMapper.fromDto(userDto);
        return userRepository.addUser(UserMapper.toDto(user));
    }

    @Override
    public List<UserDto> getAllPlayers() {
        return userRepository.allPlayers();
    }

    @Override
    public List<UserDto> findByUsername(IdentityProvider provider, String username) {
        return findByUsername(provider, username, null);
    }

    @Override
    public List<UserDto> findByUsername(IdentityProvider provider, String username, UUID tournamentId) {
        return available(userRepository.findByUsername(provider, username), tournamentId);
    }

    @Override
    public List<UserDto> findBySurname(String surname) {
        return findBySurname(surname, null);
    }

    @Override
    public List<UserDto> findBySurname(String surname, UUID tournamentId) {
        if (surname == null || surname.isBlank()) {
            return List.of();
        }
        return available(userRepository.findBySurname(surname.strip()), tournamentId);
    }

    private List<UserDto> available(List<UserDto> users, UUID tournamentId) {
        return users.stream().filter(user -> user.externallyAvailable()
                || tournamentId != null && tournamentId.equals(user.scopeTournamentId())).toList();
    }
}
