package thor.bridge_tournament.infrastructure;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.exception.BoardResultDeliveryException;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.output.BoardResultSender;
import thor.bridge_tournament.presentation.telegram.BoardResultMessages;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.Collection;
import java.util.Map;
import java.util.HashMap;
import java.util.List;
import java.util.ArrayList;

@Slf4j
@RequiredArgsConstructor
public class TelegramBoardResultSender implements BoardResultSender {
    @FunctionalInterface
    private interface Delivery {
        void send(long chatId) throws TelegramApiException;
    }

    private final JdbcTemplate jdbc;
    private final TelegramClient client;
    private final BoardResultMessages messages;
    private final DeliveryAudit audit;

    public TelegramBoardResultSender(JdbcTemplate jdbc, TelegramClient client, BoardResultMessages messages) {
        this(jdbc, client, messages, (entry, user, channel, sent) -> {});
    }

    @Override
    public void sendMessage(UUID userId, String text) {
        deliver(userId, chatId -> client.execute(SendMessage.builder().chatId(chatId).text(text).build()));
    }

    @Override
    public void sendMessage(Collection<UUID> userIds, String text) {
        List<UUID> recipients = userIds.stream().distinct().toList();
        if (recipients.isEmpty()) {
            return;
        }
        Map<UUID, List<String>> accounts = new HashMap<>();
        new NamedParameterJdbcTemplate(jdbc).query("""
                SELECT ea.user_id, ea.external_id FROM external_accounts ea
                JOIN users u ON u.id = ea.user_id
                WHERE ea.user_id IN (:users) AND ea.provider = 'TELEGRAM' AND u.removed = false
                """, Map.of("users", recipients), row -> {
                    accounts.computeIfAbsent(row.getObject(1, UUID.class), _ -> new ArrayList<>()).add(row.getString(2));
                });
        for (UUID userId : recipients) {
            try {
                long chatId = resolveChatId(userId, accounts.getOrDefault(userId, List.of()));
                client.execute(SendMessage.builder().chatId(chatId).text(text).build());
            } catch (TelegramApiException | RuntimeException error) {
                log.warn("Не удалось доставить сообщение игроку {}", userId, error);
            }
        }
    }

    @Override
    public void sendProtocol(UUID userId, PairBoardResult result, boolean ownPairPoints) {
        deliverResult(userId, result.entryId(), "protocol", chatId -> messages.sendProtocol(client, chatId, result, userId, ownPairPoints));
    }

    @Override
    public void requestConfirmation(UUID userId, PairBoardResult result) {
        deliverResult(userId, result.entryId(), "confirmation_request", chatId -> messages.requestConfirmation(client, chatId, result));
    }

    @Override
    public void sendFullResult(UUID userId, PairBoardResult result, boolean ownPairPoints) {
        deliverResult(userId, result.entryId(), "full_result", chatId -> messages.sendFullResult(client, chatId, result, userId, ownPairPoints));
    }

    @Override
    public void sendRejection(UUID userId, BoardEntryDto entry) {
        deliverResult(userId, entry.id(), "rejection", chatId -> messages.sendRejection(client, chatId, entry));
    }

    private void deliverResult(UUID userId, UUID entryId, String channel, Delivery delivery) {
        boolean sent = false;
        try {
            deliver(userId, delivery);
            sent = true;
        } finally {
            if (entryId != null) {
                try {
                    audit.record(entryId, userId, channel, sent);
                } catch (RuntimeException error) {
                    log.warn("Не удалось записать статус доставки результата {}", entryId, error);
                }
            }
        }
    }

    @FunctionalInterface
    public interface DeliveryAudit {
        void record(UUID entry, UUID user, String channel, boolean sent);
    }

    private void deliver(UUID userId, Delivery delivery) {
        Objects.requireNonNull(userId);
        try {
            long chatId = resolveChatId(userId);
            delivery.send(chatId);
        } catch (TelegramApiException | DataAccessException e) {
            throw new BoardResultDeliveryException(userId, "ошибка доставки", e);
        }
    }

    private long resolveChatId(UUID userId) {
        List<String> accounts = jdbc.queryForList("""
                SELECT ea.external_id FROM external_accounts ea
                JOIN users u ON u.id = ea.user_id
                WHERE ea.user_id = ? AND ea.provider = 'TELEGRAM' AND u.removed = false
                """, String.class, userId);
        return resolveChatId(userId, accounts);
    }

    private long resolveChatId(UUID userId, List<String> accounts) {
        List<Long> ids = accounts.stream().map(this::telegramId).flatMap(Optional::stream).distinct().toList();
        if (ids.isEmpty()) {
            throw new BoardResultDeliveryException(userId, "нет привязанного Telegram-аккаунта для отправки");
        }
        if (ids.size() != 1) {
            throw new BoardResultDeliveryException(userId, "найдено несколько Telegram-аккаунтов");
        }
        return ids.getFirst();
    }

    private Optional<Long> telegramId(String externalId) {
        if (externalId == null || !externalId.matches("[1-9][0-9]*")) {
            return Optional.empty();
        }
        try {
            return Optional.of(Long.parseLong(externalId));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }
}
