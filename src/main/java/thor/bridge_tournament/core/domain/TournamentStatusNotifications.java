package thor.bridge_tournament.core.domain;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import thor.bridge_tournament.core.domain.settings.BooleanUserSetting;
import thor.bridge_tournament.core.domain.settings.SettingKey;
import thor.bridge_tournament.core.domain.settings.UserSettingsRegistry;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.port.output.BoardResultSender;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.UserSettingsRepository;

import java.util.Collection;
import java.util.UUID;

@Slf4j
@RequiredArgsConstructor
public class TournamentStatusNotifications {
    private final UserSettingsRepository settings;
    private final UserSettingsRegistry registry;
    private final BoardResultSender sender;
    private final TransactionalManager transactions;

    public void statusChanged(Tournament tournament, Collection<UUID> players) {
        var participants = players.stream().distinct().toList();
        if (participants.isEmpty()) {
            return;
        }
        if (!(registry.get(SettingKey.NOTIFY_TOURNAMENT_STATUS) instanceof BooleanUserSetting setting)) {
            throw new IllegalStateException("Tournament status notifications require a boolean setting");
        }
        var values = settings.findForUsers(participants, setting);
        var recipients = participants.stream().filter(user -> values.getOrDefault(user, setting.defaultValue())).toList();
        if (recipients.isEmpty()) {
            return;
        }
        var message = message(tournament);
        var tournamentId = tournament.getUuid();
        var status = tournament.getStatus();
        transactions.afterCommit(() -> {
            try {
                sender.sendMessage(recipients, message);
            } catch (RuntimeException error) {
                log.warn("Не удалось отправить уведомления о статусе турнира {}: {}", tournamentId, status, error);
            }
        });
    }

    private String message(Tournament tournament) {
        return switch (tournament.getStatus()) {
            case STARTED -> "Турнир начался. Можно начинать вводить результаты: /addtournamententry.";
            case PRELIMINARY_RESULTS -> "Опубликованы предварительные результаты."
                    + " Доступны команды /tournamentresults и /tournamentprotocols.";
            case FINISHED -> "Турнир завершён. Ввод и коррекция результатов завершены.";
            case CREATED -> throw new IllegalStateException("Creation is not a status transition notification");
        };
    }
}
