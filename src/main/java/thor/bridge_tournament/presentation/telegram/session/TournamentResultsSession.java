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
import thor.bridge_tournament.core.port.dto.tournament_result.TeamTournamentReportDto;
import thor.bridge_tournament.core.port.input.TournamentResultService;
import thor.bridge_tournament.core.port.input.TournamentTeamService;
import thor.bridge_tournament.presentation.html.HtmlProtocolCreator;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public class TournamentResultsSession implements UserSession {
    private final ReportBuilder reportBuilder;
    private final String caption;
    private final String filename;
    private final long telegramUserId;
    private final long chatId;
    private final Map<String, Optional<CountType>> options = new LinkedHashMap<>();
    private boolean finished;

    public TournamentResultsSession(TournamentResultService service, HtmlProtocolCreator creator, UUID userId,
                                    UUID tournamentId, Update update) {
        this(update, "Результаты текущего турнира", "tournament-results.html", (client, chatId, selection) -> {
            TournamentReportDto report = tournamentId == null ? service.getReport(userId, selection)
                    : service.getReport(userId, tournamentId, selection);
            TournamentMessages.results(client, chatId, report.results().ranks());
            return creator.create(report);
        });
    }

    public TournamentResultsSession(TournamentTeamService service, HtmlProtocolCreator creator, UUID userId,
                                    UUID tournamentId, Update update) {
        this(update, "Командные результаты текущего турнира", "team-tournament-results.html", (client, chatId, selection) -> {
            TeamTournamentReportDto report = service.getReport(userId, tournamentId, selection);
            TournamentMessages.teamResults(client, chatId, report);
            return creator.create(report);
        });
    }

    private TournamentResultsSession(Update update, String caption, String filename, ReportBuilder reportBuilder) {
        this.reportBuilder = reportBuilder;
        this.caption = caption;
        this.filename = filename;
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
        File file = reportBuilder.build(client, chatId, selection);
        try {
            client.execute(SendDocument.builder().chatId(chatId).caption(caption)
                    .document(new InputFile(file, filename)).build());
        } finally {
            if (!file.delete()) {
                file.deleteOnExit();
            }
        }
    }

    @FunctionalInterface
    private interface ReportBuilder {
        File build(TelegramClient client, long chatId, Optional<CountType> selection) throws TelegramApiException;
    }
}
