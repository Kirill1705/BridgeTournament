package thor.bridge_tournament.presentation.telegram.session;

import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendDocument;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.InputFile;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentReportDto;
import thor.bridge_tournament.core.port.input.TournamentResultService;
import thor.bridge_tournament.presentation.html.HtmlProtocolCreator;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public class TournamentResultsSession implements UserSession {
    private final TournamentResultService service;
    private final HtmlProtocolCreator creator;
    private final UUID userId;
    private final long telegramUserId;
    private final long chatId;
    private final Map<String, Optional<CountType>> options = new LinkedHashMap<>();
    private boolean finished;

    public TournamentResultsSession(TournamentResultService service, HtmlProtocolCreator creator, UUID userId, Update update) {
        this.service = service;
        this.creator = creator;
        this.userId = userId;
        this.telegramUserId = TelegramUtils.getUser(update).getId();
        this.chatId = TelegramUtils.getChatId(update);
        String prefix = "results:" + UUID.randomUUID().toString().substring(0, 12) + ":";
        options.put(prefix + "default", Optional.empty());
        for (CountType type : CountType.values()) {
            options.put(prefix + type.name(), Optional.of(type));
        }
    }

    public void sendScoringPrompt(TelegramClient client) throws TelegramApiException {
        InlineKeyboardMarkup keyboard = InlineKeyboardMarkup.builder().keyboard(options.entrySet().stream()
                .map(option -> new InlineKeyboardRow(InlineKeyboardButton.builder()
                        .text(option.getValue().map(CountType::getFormatStandardName).orElse("Как в турнире"))
                        .callbackData(option.getKey()).build()))
                .toList()).build();
        client.execute(SendMessage.builder().chatId(chatId).text("Выберите систему подсчёта для отчёта.")
                .replyMarkup(keyboard).build());
    }

    @Override
    public synchronized boolean handleMessage(Update update, TelegramClient client) {
        if (!update.hasCallbackQuery() || TelegramUtils.getUser(update).getId() != telegramUserId
                || TelegramUtils.getChatId(update) != chatId) return false;
        Optional<CountType> selection = options.get(update.getCallbackQuery().getData());
        if (selection == null) return false;
        try {
            client.execute(AnswerCallbackQuery.builder().callbackQueryId(update.getCallbackQuery().getId()).build());
            if (!finished) {
                sendReport(client, selection);
                finished = true;
            }
            return true;
        } catch (TelegramApiException e) {
            throw new RuntimeException(e);
        }
    }

    private void sendReport(TelegramClient client, Optional<CountType> selection) throws TelegramApiException {
        TournamentReportDto report = service.getReport(userId, selection);
        TournamentMessages.results(client, chatId, report.results().ranks());
        File file = creator.create(report);
        try {
            client.execute(SendDocument.builder().chatId(chatId).caption("Результаты текущего турнира")
                    .document(new InputFile(file, "tournament-results.html")).build());
        } finally {
            if (!file.delete()) {
                file.deleteOnExit();
            }
        }
    }
}
