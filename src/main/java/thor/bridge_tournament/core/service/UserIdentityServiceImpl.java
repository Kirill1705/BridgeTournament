package thor.bridge_tournament.core.service;

import lombok.AllArgsConstructor;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.domain.identity.LinkedExternalAccount;
import thor.bridge_tournament.core.exception.AccountLinkException;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.domain.player.User;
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
import java.util.List;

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
    public Optional<ExternalIdentity> findLinkedAccount(IdentityProvider provider, String username) {
        String normalized = normalizeUsername(username);
        if (normalized == null) return Optional.empty();
        return transactionalManager.executeTransactional(() -> externalAccountRepository.findIdentityByUsername(provider, normalized));
    }

    @Override
    public Optional<ExternalIdentity> findLinkedAccount(UUID userId, IdentityProvider provider) {
        return transactionalManager.executeTransactional(() -> externalAccountRepository.findIdentityByUserId(userId, provider));
    }

    @Override
    public List<LinkedExternalAccount> listLinkedAccounts(IdentityProvider provider, String afterExternalId, int limit) {
        return transactionalManager.executeTransactional(
                () -> externalAccountRepository.findLinkedAccounts(provider, afterExternalId, limit));
    }

    @Override
    public Optional<UUID> resolve(ExternalIdentity identity, String username) {
        Objects.requireNonNull(identity, "External identity is required");
        String currentUsername = normalizeUsername(username);
        return transactionalManager.executeTransactional(() -> {
            Optional<UUID> existingId = findOrClaim(identity, currentUsername);
            if (existingId.isPresent()) {
                UserDto user = userRepository.getById(existingId.get());
                if (user.name() == null || user.name().isBlank() || user.surname() == null || user.surname().isBlank()) {
                    return Optional.empty();
                }
                userRepository.releaseUsername(identity.provider(), currentUsername, user.id());
                if (!Objects.equals(user.username(), currentUsername)) {
                    userRepository.addUser(new UserDto(user.id(), currentUsername, user.name(), user.surname(), user.sportCategory(),
                            user.externallyAvailable(), user.scopeTournamentId()));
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
        String name = User.requireSingleWordName(profile.name());
        String surname = User.requireSingleWordName(profile.surname());
        String currentUsername = normalizeUsername(profile.username());
        return transactionalManager.executeTransactional(() -> {
            Optional<UUID> existingId = findOrClaim(identity, currentUsername);
            UserDto existing = existingId.map(userRepository::getById).orElse(null);
            UserDto user = UserMapper.toDto(UserMapper.fromDto(new UserDto(existingId.orElse(null), currentUsername,
                    name, surname, profile.sportCategory(), existing == null || existing.externallyAvailable(),
                    existing == null ? null : existing.scopeTournamentId())));
            userRepository.releaseUsername(identity.provider(), currentUsername, user.id());
            UUID userId = userRepository.addUser(user, identity.provider());
            if (existingId.isEmpty()) {
                externalAccountRepository.link(identity, userId);
            }
            updateUsername(identity, currentUsername, userId);
            return userId;
        });
    }

    @Override
    public void linkByUsername(UUID userId, IdentityProvider provider, String username) {
        String normalized = normalizeUsername(username);
        if (normalized == null) {
            throw new DomainValidationException("Необходимо указать username внешнего аккаунта");
        }
        transactionalManager.executeTransactional(() -> {
            userRepository.getById(userId);
            Optional<UUID> pending = externalAccountRepository.findPendingUserIdForUpdate(provider, normalized);
            Optional<UUID> linked = externalAccountRepository.findUserIdByUsername(provider, normalized);
            if (pending.filter(id -> !id.equals(userId)).isPresent() || linked.filter(id -> !id.equals(userId)).isPresent()) {
                throw new AccountLinkException(AccountLinkException.Reason.USERNAME_LINKED);
            }
            if (linked.filter(userId::equals).isPresent()) {
                return;
            }
            if (externalAccountRepository.hasAccount(userId, provider)) {
                throw new AccountLinkException(AccountLinkException.Reason.PROVIDER_ALREADY_LINKED);
            }
            externalAccountRepository.reserveUsername(userId, provider, normalized);
        });
    }

    private Optional<UUID> findOrClaim(ExternalIdentity identity, String username) {
        Optional<UUID> existing = externalAccountRepository.findUserIdForUpdate(identity);
        if (username == null) {
            return existing;
        }
        Optional<UUID> pending = externalAccountRepository.findPendingUserIdForUpdate(identity.provider(), username);
        if (pending.isEmpty()) {
            return existing;
        }
        UUID userId = pending.get();
        if (existing.filter(id -> !id.equals(userId)).isPresent()
                || externalAccountRepository.findUserIdByUsername(identity.provider(), username).filter(id -> !id.equals(userId)).isPresent()) {
            throw new AccountLinkException(AccountLinkException.Reason.ACCOUNT_LINKED);
        }
        if (existing.isEmpty()) {
            if (externalAccountRepository.hasAccount(userId, identity.provider())) {
                throw new AccountLinkException(AccountLinkException.Reason.PROVIDER_ALREADY_LINKED);
            }
            UserDto user = userRepository.getById(userId);
            userRepository.releaseUsername(identity.provider(), username, userId);
            userRepository.addUser(new UserDto(userId, username, user.name(), user.surname(), user.sportCategory(),
                    user.externallyAvailable(), user.scopeTournamentId()), identity.provider());
            externalAccountRepository.link(identity, userId);
        }
        externalAccountRepository.removePendingUsername(identity.provider(), username);
        return pending;
    }

    private String normalizeUsername(String username) {
        String normalizedUsername = username == null ? null : username.strip().replaceFirst("^@+", "");
        return normalizedUsername == null || normalizedUsername.isBlank() ? null : normalizedUsername;
    }

    private void updateUsername(ExternalIdentity identity, String username, UUID userId) {
        List<UUID> displaced = externalAccountRepository.updateUsername(identity, username);
        for (UserDto user : userRepository.filterByIds(displaced)) {
            if (!user.id().equals(userId) && user.username() != null
                    && user.username().strip().replaceFirst("^@+", "").equalsIgnoreCase(username)) {
                userRepository.addUser(new UserDto(user.id(), null, user.name(), user.surname(), user.sportCategory(),
                        user.externallyAvailable(), user.scopeTournamentId()));
            }
        }
    }
}
