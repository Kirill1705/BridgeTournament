package thor.bridge_tournament.presentation.telegram;

import lombok.RequiredArgsConstructor;
import org.telegram.telegrambots.meta.api.methods.send.SendDocument;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.InputFile;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.domain.board.BoardEntryStatus;
import thor.bridge_tournament.presentation.html.HtmlProtocolCreator;

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@RequiredArgsConstructor
public class BoardResultMessages {
    private final HtmlProtocolCreator protocolCreator;

    public void sendProtocol(TelegramClient client, long chatId, PairBoardResult result, UUID userId) throws TelegramApiException {
        sendProtocol(client, chatId, result, "Номер сдачи", requireEntry(result).board().number(), userId);
    }

    public void sendProtocol(TelegramClient client, long chatId, PairBoardResult result,
                             String boardLabel, int boardNumber, UUID userId) throws TelegramApiException {
        requireApproved(result);
        int fileBoardNumber = findEntry(result).map(entry -> entry.board().number()).orElse(boardNumber);
        var file = protocolCreator.create(result.protocol(), result.countType());
        try {
            client.execute(SendDocument.builder().chatId(chatId)
                    .caption(String.format(Locale.ROOT, "%s: %d. Очки: %d. %s: %.2f",
                            boardLabel, boardNumber, result.points(), result.countType(), duplicatePointsFor(result, userId)))
                    .document(new InputFile(file, "board-" + fileBoardNumber + "-protocol.html")).build());
        } finally {
            if (!file.delete()) {
                file.deleteOnExit();
            }
        }
    }

    public void requestConfirmation(TelegramClient client, long chatId, PairBoardResult result) throws TelegramApiException {
        var keyboard = InlineKeyboardMarkup.builder().keyboardRow(new InlineKeyboardRow(
                confirmationButton(result, "Подтвердить", BoardEntryConfirmationCallback.Action.CONFIRM),
                confirmationButton(result, "Отклонить", BoardEntryConfirmationCallback.Action.REJECT))).build();
        client.execute(SendMessage.builder().chatId(chatId)
                .text(detailsWithScore(formatEntry(requireEntry(result)), result.points()))
                .replyMarkup(keyboard).build());
    }

    public void sendFullResult(TelegramClient client, long chatId, PairBoardResult result, UUID userId) throws TelegramApiException {
        requireApproved(result);
        client.execute(SendMessage.builder().chatId(chatId).text(formatEntry(requireEntry(result))).build());
        sendProtocol(client, chatId, result, userId);
    }

    private double duplicatePointsFor(PairBoardResult result, UUID userId) {
        var ew = requireEntry(result).ew();
        double points = result.duplicatePoints();
        if (ew != null && (ew.firstPlayer().id().equals(userId) || ew.secondPlayer().id().equals(userId))) {
            points = "MP".equals(result.countType()) ? 100d - points : -points;
        }
        return points == 0d ? 0d : points;
    }

    public void sendRejection(TelegramClient client, long chatId, BoardEntryDto entry) throws TelegramApiException {
        client.execute(SendMessage.builder().chatId(chatId).text("Результат сдачи № " + entry.board().number()
                + " отклонён. Введите результат заново.").build());
    }

    public static String detailsWithScore(String entryDetails, int points) {
        return entryDetails + "\nОчки (NS): " + points;
    }

    private void requireApproved(PairBoardResult result) {
        if (result.status() != BoardEntryStatus.APPROVED) {
            throw new IllegalArgumentException("A draft cannot be sent as an approved protocol");
        }
    }

    public static String formatEntry(String boardLabel, int boardNumber, String contract, String declarer,
                                     String lead, String result) {
        return boardLabel + ": " + boardNumber + "\nКонтракт: " + formatSuit(contract) + " "
                + (declarer == null ? "" : declarer) + "\nАтака: " + formatSuit(lead) + "\nРезультат: " + result;
    }

    private String formatEntry(BoardEntryDto entry) {
        String result = entry.result() == 0 ? "=" : (entry.result() > 0 ? "+" : "") + entry.result();
        return formatEntry("Номер сдачи", entry.board().number(), entry.contract(), entry.declarer(), entry.lead(), result);
    }

    private static String formatSuit(String value) {
        if (value == null) {
            return "";
        }
        if (value.equalsIgnoreCase("pass")) {
            return value;
        }
        return value.replace("S", "♠").replace("s", "♠")
                .replace("H", "♥").replace("h", "♥")
                .replace("D", "♦").replace("d", "♦")
                .replace("C", "♣").replace("c", "♣");
    }

    private Optional<BoardEntryDto> findEntry(PairBoardResult result) {
        if (result.entry() != null) {
            return Optional.of(result.entry());
        }
        return result.protocol().keySet().stream().filter(entry -> entry.id().equals(result.entryId())).findFirst();
    }

    private BoardEntryDto requireEntry(PairBoardResult result) {
        return findEntry(result).orElseThrow(() -> new IllegalArgumentException("The result's protocol must contain its entry"));
    }

    private InlineKeyboardButton confirmationButton(PairBoardResult result, String title,
                                                    BoardEntryConfirmationCallback.Action action) {
        return InlineKeyboardButton.builder().text(title)
                .callbackData(new BoardEntryConfirmationCallback(result.entryId(), action, result.revision()).encode()).build();
    }
}
