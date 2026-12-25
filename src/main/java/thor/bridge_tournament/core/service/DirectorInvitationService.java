package thor.bridge_tournament.core.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.port.output.ConfirmationSender.DirectorInvitation;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.CurrentTournamentRepository;
import thor.bridge_tournament.core.port.output.repository.DirectorInvitationRepository;
import thor.bridge_tournament.core.port.output.repository.DirectorInvitationRepository.Target;
import thor.bridge_tournament.core.port.output.repository.ExternalAccountRepository;

import java.util.Optional;
import java.util.UUID;

@RequiredArgsConstructor
@Slf4j
public class DirectorInvitationService {
    private final DirectorInvitationRepository invitations;
    private final ExternalAccountRepository accounts;
    private final CurrentTournamentRepository bindings;
    private final TransactionalManager transactions;

    public record Pending(UUID token, long telegramId) {}

    public Optional<Pending> issue(DirectorInvitation invitation) {
        UUID director = invitation.directorId();
        UUID tournament = invitation.tournamentId();
        Optional<ExternalIdentity> account = accounts.findIdentityByUserId(director, IdentityProvider.TELEGRAM);
        if (account.isEmpty() || bindings.getTournamentIdByTd(director).filter(tournament::equals).isPresent()) {
            log.info("director_invite_skipped tournament_id={} director_id={} reason={}", tournament, director,
                    account.isEmpty() ? "no_telegram" : "already_selected");
            return Optional.empty();
        }
        long telegramId;
        try {
            String externalId = account.get().externalId();
            telegramId = Long.parseLong(externalId);
            if (telegramId <= 0 || !Long.toString(telegramId).equals(externalId)) throw new NumberFormatException();
        } catch (NumberFormatException error) {
            log.warn("director_invite_skipped tournament_id={} director_id={} reason=invalid_telegram_id", tournament, director);
            return Optional.empty();
        }
        UUID token = UUID.randomUUID();
        invitations.save(token, tournament, director, telegramId);
        return Optional.of(new Pending(token, telegramId));
    }

    public Optional<Target> decide(UUID token, long telegramId, boolean accept) {
        return transactions.executeTransactional(() -> decideLocked(token, telegramId, accept));
    }

    private Optional<Target> decideLocked(UUID token, long telegramId, boolean accept) {
        Optional<UUID> linked = accounts.findUserIdForUpdate(new ExternalIdentity(IdentityProvider.TELEGRAM, Long.toString(telegramId)));
        if (linked.isEmpty()) return Optional.empty();
        UUID director = linked.get();
        Optional<Target> target = invitations.consume(token, director, telegramId);
        if (target.isEmpty()) return Optional.empty();
        UUID tournament = target.get().id();
        if (accept) bindings.switchTd(tournament, director);
        transactions.afterCommit(() -> log.info("director_invite_decided tournament_id={} director_id={} accepted={}",
                tournament, director, accept));
        return target;
    }
}
