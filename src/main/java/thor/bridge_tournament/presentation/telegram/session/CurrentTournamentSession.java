package thor.bridge_tournament.presentation.telegram.session;

import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.tournament.CurrentTournamentsDto;
import thor.bridge_tournament.core.port.dto.tournament.CurrentTournamentsDto.TournamentDetails;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.TournamentSettingsService;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.state.settings.SettingsState;

import java.util.Arrays;
import java.util.UUID;
import java.util.stream.Collectors;

public class CurrentTournamentSession implements UserSession {
    private static final String PAIRS = "pairs";
    private static final String TEAMS = "teams";
    private static final String SETTINGS = "settings";

    private final TournamentService service;
    private final TournamentSettingsService settings;
    private final UUID userId;
    private final long telegramId;
    private final long chatId;
    private UUID tournamentId;
    private String rosterToken;

    public CurrentTournamentSession(TournamentService service, TournamentSettingsService settings, UUID userId, Update opened) {
        this.service = service;
        this.settings = settings;
        this.userId = userId;
        this.telegramId = TelegramUtils.getUser(opened).getId();
        this.chatId = TelegramUtils.getChatId(opened);
    }

    public boolean showTournament(TelegramClient client) throws TelegramApiException {
        if (userId == null) {
            TournamentMessages.send(client, chatId, "В /profile выберите «Зарегистрироваться».");
            return false;
        }
        return showTournament(client, currentTournament());
    }

    @Override
    public boolean handleMessage(Update update, TelegramClient client) {
        if (!update.hasCallbackQuery() || TelegramUtils.getUser(update).getId() != telegramId
                || TelegramUtils.getChatId(update) != chatId) return false;
        CallbackQuery callback = update.getCallbackQuery();
        String selected = callback.getData();
        try {
            client.execute(AnswerCallbackQuery.builder().callbackQueryId(callback.getId()).build());
            if (rosterToken != null) {
                if ((rosterToken + PAIRS).equals(selected)) return showDetails(client, PAIRS);
                if ((rosterToken + TEAMS).equals(selected)) return showDetails(client, TEAMS);
                if ((rosterToken + SETTINGS).equals(selected)) return showDetails(client, SETTINGS);
            }
            return false;
        } catch (TelegramApiException error) {
            throw new RuntimeException(error);
        }
    }

    private boolean showTournament(TelegramClient client, TournamentDetails details) throws TelegramApiException {
        if (details == null) {
            TournamentMessages.send(client, chatId, "У вас нет текущего турнира.");
            return false;
        }
        tournamentId = details.tournament().id();
        rosterToken = newToken();
        send(client, TournamentMessages.currentSummary(details.tournament(), details.players().pairs().size()),
                button("Посмотреть пары", rosterToken + PAIRS), button("Посмотреть команды", rosterToken + TEAMS),
                button("Посмотреть настройки турнира", rosterToken + SETTINGS));
        return true;
    }

    private boolean showDetails(TelegramClient client, String action) throws TelegramApiException {
        TournamentDetails details = currentTournament();
        if (details == null || !details.tournament().id().equals(tournamentId)) {
            rosterToken = null;
            TournamentMessages.send(client, chatId, "Текущий турнир изменился.");
            return !showTournament(client, details);
        }
        switch (action) {
            case PAIRS -> TournamentMessages.pairs(client, chatId, details.players());
            case TEAMS -> TournamentMessages.teams(client, chatId, details.players().teams());
            case SETTINGS -> {
                String values = settings.readSettings(userId, tournamentId).stream()
                        .map(value -> value.setting().title() + ": " + SettingsState.displayValue(value.value()))
                        .collect(Collectors.joining("\n", "Настройки турнира\n\n", ""));
                TournamentMessages.send(client, chatId, values);
            }
        }
        return false;
    }

    private TournamentDetails currentTournament() {
        CurrentTournamentsDto tournaments = service.getCurrentTournaments(userId);
        return tournaments.playerTournament() != null ? tournaments.playerTournament() : tournaments.directorTournament();
    }

    private void send(TelegramClient client, String text, InlineKeyboardButton... actions) throws TelegramApiException {
        client.execute(SendMessage.builder().chatId(chatId).text(text)
                .replyMarkup(InlineKeyboardMarkup.builder()
                        .keyboard(Arrays.stream(actions).map(InlineKeyboardRow::new).toList()).build()).build());
    }

    private InlineKeyboardButton button(String text, String value) {
        return InlineKeyboardButton.builder().text(text).callbackData(value).build();
    }

    private static String newToken() {
        return UUID.randomUUID().toString().substring(0, 8) + ":current:";
    }
}
