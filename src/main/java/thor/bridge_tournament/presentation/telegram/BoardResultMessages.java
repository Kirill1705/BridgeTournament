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
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;
import thor.bridge_tournament.core.domain.board.BoardEntryStatus;
import thor.bridge_tournament.presentation.html.HtmlProtocolCreator;

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.io.File;

@RequiredArgsConstructor
public class BoardResultMessages {
    private final HtmlProtocolCreator protocolCreator;

    public void sendProtocol(TelegramClient client, long chatId, PairBoardResult result, UUID userId) throws TelegramApiException {
        sendProtocol(client, chatId, result, userId, false);
    }

    public void sendProtocol(TelegramClient client, long chatId, PairBoardResult result, UUID userId,
                             boolean ownPairPoints) throws TelegramApiException {
        sendProtocol(client, chatId, result, "Номер сдачи", requireEntry(result).board().number(), userId, ownPairPoints);
    }

    public void sendProtocol(TelegramClient client, long chatId, PairBoardResult result,
                             String boardLabel, int boardNumber, UUID userId) throws TelegramApiException {
        sendProtocol(client, chatId, result, boardLabel, boardNumber, userId, false);
    }

    private void sendProtocol(TelegramClient client, long chatId, PairBoardResult result,
                              String boardLabel, int boardNumber, UUID userId, boolean ownPairPoints) throws TelegramApiException {
        requireApproved(result);
        int fileBoardNumber = findEntry(result).map(entry -> entry.board().number()).orElse(boardNumber);
        String caption = protocolCaption(result, userId, ownPairPoints);
        File file;
        if (result.openingLeads() == null && result.teamProtocol() == null) {
            file = protocolCreator.create(result.protocol(), result.countType());
        } else {
            var protocol = new TournamentProtocolDto(requireEntry(result).board(), result.protocol(),
                    result.countType(), result.teamProtocol());
            file = result.openingLeads() == null ? protocolCreator.create(protocol)
                    : protocolCreator.create(protocol, result.openingLeads());
        }
        sendProtocolDocument(client, chatId, fileBoardNumber, caption, file);
    }

    public void sendProtocol(TelegramClient client, long chatId, TournamentProtocolDto protocol) throws TelegramApiException {
        sendProtocolDocument(client, chatId, protocol.board().number(), null, protocolCreator.create(protocol));
    }

    private void sendProtocolDocument(TelegramClient client, long chatId, int boardNumber, String caption, File file)
            throws TelegramApiException {
        try {
            client.execute(SendDocument.builder().chatId(chatId)
                    .caption(caption)
                    .document(new InputFile(file, "board-" + boardNumber + "-protocol.html")).build());
        } finally {
            if (!file.delete()) {
                file.deleteOnExit();
            }
        }
    }

    public void requestConfirmation(TelegramClient client, long chatId, PairBoardResult result) throws TelegramApiException {
        InlineKeyboardMarkup keyboard = InlineKeyboardMarkup.builder().keyboardRow(new InlineKeyboardRow(
                confirmationButton(result, "Подтвердить", BoardEntryConfirmationCallback.Action.CONFIRM),
                confirmationButton(result, "Отклонить", BoardEntryConfirmationCallback.Action.REJECT))).build();
        client.execute(SendMessage.builder().chatId(chatId)
                .text(detailsWithScore(formatEntry(requireEntry(result)), result.points()))
                .replyMarkup(keyboard).build());
    }

    public void sendFullResult(TelegramClient client, long chatId, PairBoardResult result, UUID userId) throws TelegramApiException {
        sendFullResult(client, chatId, result, userId, false);
    }

    public void sendFullResult(TelegramClient client, long chatId, PairBoardResult result, UUID userId,
                               boolean ownPairPoints) throws TelegramApiException {
        requireApproved(result);
        client.execute(SendMessage.builder().chatId(chatId).text(formatEntry(requireEntry(result))).build());
        sendProtocol(client, chatId, result, userId, ownPairPoints);
    }

    private String protocolCaption(PairBoardResult result, UUID userId, boolean ownPairPoints) {
        BoardEntryDto entry = requireEntry(result);
        boolean personal = ownPairPoints && (isPlayer(entry.ns(), userId) || isPlayer(entry.ew(), userId));
        return String.format(Locale.ROOT, "%s для %s: %.2f", result.countType(), personal ? "вашей оси" : "NS",
                duplicatePointsFor(result, personal ? userId : null));
    }

    private double duplicatePointsFor(PairBoardResult result, UUID userId) {
        PairDto ew = requireEntry(result).ew();
        double points = result.duplicatePoints();
        if (isPlayer(ew, userId)) {
            points = "MP".equals(result.countType()) ? 100d - points : -points;
        }
        return points == 0d ? 0d : points;
    }

    private boolean isPlayer(PairDto pair, UUID userId) {
        return pair != null && (pair.firstPlayer().id().equals(userId) || pair.secondPlayer().id().equals(userId));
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
