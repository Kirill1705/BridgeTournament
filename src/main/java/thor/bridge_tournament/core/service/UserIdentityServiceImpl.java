package thor.bridge_tournament.core.service;

import lombok.AllArgsConstructor;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.domain.identity.LinkedExternalAccount;
import thor.bridge_tournament.core.exception.AccountLinkException;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.domain.player.User;
import thor.bridge_tournament.core.domain.player.ProfileField;
import thor.bridge_tournament.core.domain.player.SportCategory;
import thor.bridge_tournament.core.mapping.UserMapper;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.UserTournamentContextDto;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.ExternalAccountRepository;
import thor.bridge_tournament.core.port.output.repository.UserRepository;
import thor.bridge_tournament.core.port.output.repository.UserContextRepository;
import thor.bridge_tournament.core.port.output.repository.UserProfileMergeRepository;

import java.math.BigDecimal;
import java.math.RoundingMode;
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
    private final UserProfileMergeRepository profileMerges;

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
    public UserDto getProfile(UUID userId, ExternalIdentity identity) {
        return transactionalManager.executeTransactional(() -> {
            if (externalAccountRepository.findIdentityByUserId(userId, identity.provider()).filter(identity::equals).isEmpty()) {
                throw unlinkedProfile();
            }
            return userRepository.getById(userId);
        });
    }

    @Override
    public UserDto updateProfile(UUID userId, ExternalIdentity identity, ProfileField field, String input) {
        return transactionalManager.executeTransactional(() -> {
            if (externalAccountRepository.findUserIdForUpdate(identity).filter(userId::equals).isEmpty()) {
                throw unlinkedProfile();
            }
            return saveField(userId, field, input);
        });
    }

    @Override
    public UserDto getOwnProfile(UUID authenticatedUserId) {
        return userRepository.getById(authenticatedUserId);
    }

    @Override
    public UserDto updateOwnProfile(UUID authenticatedUserId, ProfileField field, String input) {
        return transactionalManager.executeTransactional(() -> saveField(authenticatedUserId, field, input));
    }

    private UserDto saveField(UUID userId, ProfileField field, String input) {
        UserDto current = userRepository.getById(userId);
        String name = field == ProfileField.NAME ? User.requireSingleWordName(input) : current.name();
        String surname = field == ProfileField.SURNAME ? User.requireSingleWordName(input) : current.surname();
        Double category = field == ProfileField.SPORT_CATEGORY ? parseSportCategory(input) : current.sportCategory();
        UserDto updated = new UserDto(userId, current.username(), name, surname, category,
                current.externallyAvailable(), current.scopeTournamentId());
        userRepository.addUser(updated);
        return updated;
    }

    @Override
    public Optional<UUID> transferTelegramAccount(UUID userId, long previousTelegramId, long newTelegramId, String username) {
        ExternalIdentity previous = new ExternalIdentity(IdentityProvider.TELEGRAM, Long.toString(previousTelegramId));
        ExternalIdentity replacement = new ExternalIdentity(IdentityProvider.TELEGRAM, Long.toString(newTelegramId));
        String normalized = normalizeUsername(username);
        if (previousTelegramId == newTelegramId || normalized == null) {
            throw new DomainValidationException("Нужен другой аккаунт Telegram с username.");
        }
        return transactionalManager.executeTransactional(() -> {
            boolean previousFirst = previousTelegramId < newTelegramId;
            Optional<UUID> first = externalAccountRepository.findUserIdForUpdate(previousFirst ? previous : replacement);
            Optional<UUID> second = externalAccountRepository.findUserIdForUpdate(previousFirst ? replacement : previous);
            Optional<UUID> owner = previousFirst ? first : second;
            Optional<UUID> destination = previousFirst ? second : first;
            if (owner.filter(userId::equals).isEmpty()) throw unlinkedProfile();
            if (externalAccountRepository.findPendingUserIdForUpdate(IdentityProvider.TELEGRAM, normalized)
                    .filter(reserved -> destination.filter(reserved::equals).isEmpty()).isPresent()) {
                throw new DomainValidationException("Новый Telegram-аккаунт зарезервирован для другого профиля.");
            }
            if (destination.filter(userId::equals).isPresent()) {
                throw new DomainValidationException("Новый аккаунт уже привязан к этому профилю.");
            }
            destination.ifPresent(target -> profileMerges.merge(userId, target));
            UserDto profile = userRepository.getById(userId);
            userRepository.releaseUsername(IdentityProvider.TELEGRAM, normalized, userId);
            userRepository.addUser(new UserDto(userId, normalized, profile.name(), profile.surname(), profile.sportCategory(),
                    profile.externallyAvailable(), profile.scopeTournamentId()), IdentityProvider.TELEGRAM);
            externalAccountRepository.replaceIdentity(previous, replacement, userId);
            updateUsername(replacement, normalized, userId);
            return destination;
        });
    }

    private Double parseSportCategory(String input) {
        String value = input.strip().replace(',', '.');
        try {
            double category = new SportCategory(value.equals("-") ? null : Double.parseDouble(value)).value();
            return BigDecimal.valueOf(category).setScale(1, RoundingMode.HALF_UP).doubleValue();
        } catch (NumberFormatException ignored) {
            throw new DomainValidationException("Укажите спортивный разряд числом от −5 до 5 или введите «-».");
        }
    }

    private DomainValidationException unlinkedProfile() {
        return new DomainValidationException("Этот Telegram-аккаунт больше не привязан к профилю.");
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

    @Override
    public void linkVerifiedAccount(UUID userId, ExternalIdentity identity, String username) {
        IdentityProvider provider = identity.provider();
        String normalized = normalizeUsername(username);
        transactionalManager.executeTransactional(() -> {
            if (externalAccountRepository.findUserIdForUpdate(identity).isPresent()) {
                throw new AccountLinkException(AccountLinkException.Reason.ACCOUNT_LINKED);
            }
            Optional<String> reserved = externalAccountRepository.findPendingUsernameForUpdate(userId, provider);
            if (reserved.filter(value -> !value.equalsIgnoreCase(normalized)).isPresent()
                    || externalAccountRepository.hasAccount(userId, provider)) {
                throw new AccountLinkException(AccountLinkException.Reason.PROVIDER_ALREADY_LINKED);
            }
            if (normalized != null && externalAccountRepository.findPendingUserIdForUpdate(provider, normalized)
                    .filter(owner -> !owner.equals(userId)).isPresent()) {
                throw new AccountLinkException(AccountLinkException.Reason.USERNAME_LINKED);
            }
            attach(userId, identity, normalized);
            reserved.ifPresent(value -> externalAccountRepository.removePendingUsername(provider, value));
            updateUsername(identity, normalized, userId);
        });
    }

    private void attach(UUID userId, ExternalIdentity identity, String username) {
        UserDto user = userRepository.getById(userId);
        userRepository.releaseUsername(identity.provider(), username, userId);
        userRepository.addUser(new UserDto(userId, username, user.name(), user.surname(), user.sportCategory(),
                user.externallyAvailable(), user.scopeTournamentId()), identity.provider());
        externalAccountRepository.link(identity, userId);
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
            attach(userId, identity, username);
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
