package thor.bridge_tournament.infrastructure;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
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

@RequiredArgsConstructor
public class TelegramBoardResultSender implements BoardResultSender {
    @FunctionalInterface
    private interface Delivery {
        void send(long chatId) throws TelegramApiException;
    }

    private final JdbcTemplate jdbc;
    private final TelegramClient client;
    private final BoardResultMessages messages;

    @Override
    public void sendProtocol(UUID userId, PairBoardResult result) {
        deliver(userId, chatId -> messages.sendProtocol(client, chatId, result, userId));
    }

    @Override
    public void requestConfirmation(UUID userId, PairBoardResult result) {
        deliver(userId, chatId -> messages.requestConfirmation(client, chatId, result));
    }

    @Override
    public void sendFullResult(UUID userId, PairBoardResult result) {
        deliver(userId, chatId -> messages.sendFullResult(client, chatId, result, userId));
    }

    @Override
    public void sendRejection(UUID userId, BoardEntryDto entry) {
        deliver(userId, chatId -> messages.sendRejection(client, chatId, entry));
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
        var ids = jdbc.queryForList("""
                SELECT ea.external_id FROM external_accounts ea
                JOIN users u ON u.id = ea.user_id
                WHERE ea.user_id = ? AND ea.provider = 'TELEGRAM' AND u.removed = false
                """, String.class, userId).stream().map(this::telegramId).flatMap(Optional::stream).distinct().toList();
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
