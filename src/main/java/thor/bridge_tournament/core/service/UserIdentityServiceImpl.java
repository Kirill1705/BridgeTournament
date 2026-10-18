package thor.bridge_tournament.core.service;

import lombok.AllArgsConstructor;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.mapping.UserMapper;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.UserTournamentContextDto;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.ExternalAccountRepository;
import thor.bridge_tournament.core.port.output.repository.UserRepository;
import thor.bridge_tournament.core.port.output.repository.UserContextRepository;

import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@AllArgsConstructor
public class UserIdentityServiceImpl implements UserIdentityService {
    private final ExternalAccountRepository externalAccountRepository;
    private final UserRepository userRepository;
    private final TransactionalManager transactionalManager;
    private final UserContextRepository userContextRepository;

    @Override
    public Map<ExternalIdentity, UserTournamentContextDto> getTournamentContexts(Collection<ExternalIdentity> identities) {
        return userContextRepository.getTournamentContexts(identities);
    }

    @Override
    public Optional<UUID> resolve(ExternalIdentity identity, String username) {
        Objects.requireNonNull(identity, "External identity is required");
        String currentUsername = normalizeUsername(username);
        return transactionalManager.executeTransactional(() -> {
            var existingId = externalAccountRepository.findUserIdForUpdate(identity);
            if (existingId.isPresent()) {
                var user = userRepository.getById(existingId.get());
                if (user.name() == null || user.name().isBlank() || user.surname() == null || user.surname().isBlank()) {
                    return Optional.empty();
                }
                userRepository.releaseUsername(identity.provider(), currentUsername, user.id());
                if (!Objects.equals(user.username(), currentUsername)) {
                    userRepository.addUser(new UserDto(user.id(), currentUsername, user.name(), user.surname(), user.sportCategory()));
                }
                updateUsername(identity, currentUsername, user.id());
                return Optional.of(user.id());
            }
            return Optional.empty();
        });
    }

    @Override
    public UUID register(ExternalIdentity identity, UserDto profile) {
        Objects.requireNonNull(identity, "External identity is required");
        Objects.requireNonNull(profile, "User profile is required");
        if (profile.name() == null || profile.name().isBlank() || profile.surname() == null || profile.surname().isBlank()) {
            throw new DomainValidationException("Для регистрации необходимо указать имя и фамилию");
        }
        String currentUsername = normalizeUsername(profile.username());
        return transactionalManager.executeTransactional(() -> {
            var existingId = externalAccountRepository.findUserIdForUpdate(identity);
            var user = UserMapper.toDto(UserMapper.fromDto(new UserDto(existingId.orElse(null), currentUsername,
                    profile.name().strip(), profile.surname().strip(), profile.sportCategory())));
            userRepository.releaseUsername(identity.provider(), currentUsername, user.id());
            UUID userId = existingId.isPresent() ? userRepository.addUser(user) : userRepository.addUser(user, identity.provider());
            if (existingId.isEmpty()) {
                externalAccountRepository.link(identity, userId);
            }
            updateUsername(identity, currentUsername, userId);
            return userId;
        });
    }

    private String normalizeUsername(String username) {
        String normalizedUsername = username == null ? null : username.strip().replaceFirst("^@+", "");
        return normalizedUsername == null || normalizedUsername.isBlank() ? null : normalizedUsername;
    }

    private void updateUsername(ExternalIdentity identity, String username, UUID userId) {
        var displaced = externalAccountRepository.updateUsername(identity, username);
        for (var user : userRepository.filterByIds(displaced)) {
            if (!user.id().equals(userId) && user.username() != null
                    && user.username().strip().replaceFirst("^@+", "").equalsIgnoreCase(username)) {
                userRepository.addUser(new UserDto(user.id(), null, user.name(), user.surname(), user.sportCategory()));
            }
        }
    }
}
