package thor.bridge_tournament.core.domain;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import thor.bridge_tournament.core.domain.board.BoardEntryStatus;
import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.domain.settings.BooleanUserSetting;
import thor.bridge_tournament.core.domain.settings.SettingKey;
import thor.bridge_tournament.core.domain.settings.UserSettingsRegistry;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.OpeningLeadsDto;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TeamBoardProtocolDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;
import thor.bridge_tournament.core.port.input.TournamentTeamService;
import thor.bridge_tournament.core.port.output.BoardAnalysisCalculator;
import thor.bridge_tournament.core.port.output.BoardResultSender;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.UserSettingsRepository;

import java.util.Collection;
import java.util.List;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.Map;

@Slf4j
@RequiredArgsConstructor
public class BoardEntryWorkflow {
    private final UserSettingsRepository settings;
    private final UserSettingsRegistry registry;
    private final BoardResultSender sender;
    private final TransactionalManager transactions;
    private final TournamentTeamService teams;
    private final BoardAnalysisCalculator analysis;

    public Set<UUID> requiredConfirmers(UUID writer, PairDto ns, PairDto ew) {
        Set<UUID> northSouth = players(ns);
        Set<UUID> eastWest = players(ew);
        // Standalone results and directors outside both pairs have no opposing pair.
        Set<UUID> opponents = northSouth.contains(writer) ? eastWest
                : eastWest.contains(writer) ? northSouth : Set.of();
        return enabled(opponents, SettingKey.REQUEST_RESULT_CONFIRMATION);
    }

    public void afterSaved(PairBoardResult result) {
        afterSaved(result, null);
    }

    public PairBoardResult afterSaved(PairBoardResult result, TournamentDto tournament) {
        return result.status() == BoardEntryStatus.APPROVED ? afterApproved(result, tournament) : result;
    }

    public void afterDraftSaved(PairBoardResult result, Set<UUID> recipients) {
        Set<UUID> confirmers = Set.copyOf(recipients);
        transactions.afterCommit(() -> confirmers.forEach(user -> safely(user, () -> sender.requestConfirmation(user, result))));
    }

    public boolean isOpponent(BoardEntryDto entry, UUID userId) {
        if (entry.writer().id().equals(userId)) {
            return false;
        }
        Set<UUID> ns = players(entry.ns());
        Set<UUID> ew = players(entry.ew());
        UUID writer = entry.writer().id();
        return ns.contains(writer) && ew.contains(userId) || ew.contains(writer) && ns.contains(userId);
    }

    public void afterPlayerReplaced(UUID userId, List<BoardEntryDto> drafts, CountType countType) {
        List<BoardEntryDto> awaitingConfirmation = drafts.stream().filter(entry -> isOpponent(entry, userId)).toList();
        if (awaitingConfirmation.isEmpty() || !enabled(Set.of(userId), SettingKey.REQUEST_RESULT_CONFIRMATION).contains(userId)) {
            return;
        }
        for (BoardEntryDto entry : awaitingConfirmation) {
            afterDraftSaved(BoardEntryResults.calculate(entry, List.of(), countType.createCalculator(), countType.getFormatStandardName()),
                    Set.of(userId));
        }
    }

    private PairBoardResult afterApproved(PairBoardResult result, TournamentDto tournament) {
        BoardEntryDto entry = result.entry();
        Set<UUID> others = new HashSet<>(players(entry.ns()));
        others.addAll(players(entry.ew()));
        others.remove(entry.writer().id());
        Set<UUID> recipients = enabled(others, SettingKey.NOTIFY_OWN_BOARD_RESULTS);
        Set<UUID> protocolRecipients = new LinkedHashSet<>();
        protocolRecipients.add(entry.writer().id());
        protocolRecipients.addAll(recipients);
        Set<UUID> ownPairPoints = enabled(protocolRecipients, SettingKey.SHOW_OWN_PAIR_POINTS);
        Set<UUID> withLeads = OpeningLeadsDto.applicable(entry)
                ? enabled(protocolRecipients, SettingKey.SHOW_OPENING_LEADS) : Set.of();
        Map<UUID, TeamBoardProtocolDto> teamProtocols = tournament == null ? Map.of()
                : teams.boardProtocols(tournament, new TournamentProtocolDto(entry.board(), result.protocol(), result.countType()),
                        protocolRecipients);
        PairBoardResult writerResult = resultFor(result, teamProtocols.get(entry.writer().id()));
        transactions.afterCommit(() -> {
            if (!withLeads.isEmpty()) {
                CompletableFuture<OpeningLeadsDto> leads = calculateLeads(entry);
                // Attach every callback before starting any potentially slow Telegram deliveries.
                withLeads.forEach(user -> leads.whenCompleteAsync((values, failure) -> {
                    log.info("protocol_leads entry_id={} revision={} user_id={} included={} fallback={}",
                            entry.id(), entry.revision(), user, values != null,
                            failure == null ? null : failure.getClass().getSimpleName());
                    PairBoardResult personal = resultFor(result, teamProtocols.get(user));
                    deliver(user, values == null ? personal : personal.withOpeningLeads(values), ownPairPoints.contains(user));
                }, Thread::startVirtualThread));
            }
            for (UUID user : protocolRecipients) {
                if (!withLeads.contains(user)) {
                    deliver(user, resultFor(result, teamProtocols.get(user)), ownPairPoints.contains(user));
                }
            }
        });
        return writerResult;
    }

    private CompletableFuture<OpeningLeadsDto> calculateLeads(BoardEntryDto entry) {
        try {
            return analysis.openingLeads(entry);
        } catch (RuntimeException error) {
            log.warn("protocol_leads_unavailable entry_id={}", entry.id(), error);
            return CompletableFuture.failedFuture(error);
        }
    }

    private void deliver(UUID user, PairBoardResult result, boolean ownPairPoints) {
        safely(user, () -> {
            if (user.equals(result.entry().writer().id())) sender.sendProtocol(user, result, ownPairPoints);
            else sender.sendFullResult(user, result, ownPairPoints);
        });
    }

    private PairBoardResult resultFor(PairBoardResult result, TeamBoardProtocolDto teamProtocol) {
        return teamProtocol == null ? result : result.withTeamProtocol(teamProtocol);
    }

    public void afterRejected(BoardEntryDto entry) {
        transactions.afterCommit(() -> safely(entry.writer().id(), () -> sender.sendRejection(entry.writer().id(), entry)));
    }

    private Set<UUID> enabled(Collection<UUID> userIds, SettingKey key) {
        if (userIds.isEmpty()) {
            return Set.of();
        }
        if (!(registry.get(key) instanceof BooleanUserSetting setting)) {
            throw new IllegalStateException("Expected a boolean setting: " + key);
        }
        Map<UUID, Boolean> values = settings.findForUsers(userIds, setting);
        return userIds.stream().filter(user -> values.getOrDefault(user, setting.defaultValue())).collect(Collectors.toUnmodifiableSet());
    }

    private Set<UUID> players(PairDto pair) {
        return pair == null ? Set.of() : Stream.of(pair.firstPlayer(), pair.secondPlayer())
                .filter(java.util.Objects::nonNull).map(UserDto::id).collect(Collectors.toUnmodifiableSet());
    }

    private void safely(UUID userId, Runnable send) {
        try {
            send.run();
        } catch (RuntimeException e) {
            // The result is already committed; one unavailable recipient must not stop the rest.
            log.warn("Не удалось доставить уведомление о результате игроку {}", userId, e);
        }
    }
}
