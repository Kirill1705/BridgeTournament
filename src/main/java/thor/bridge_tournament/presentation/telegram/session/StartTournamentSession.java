package thor.bridge_tournament.presentation.telegram.session;

import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.dto.tournament.TournamentPlayers;
import thor.bridge_tournament.core.port.dto.tournament.TournamentStartOptionsDto;
import thor.bridge_tournament.core.port.dto.tournament.TeamTournamentStartDto;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;

import java.util.UUID;

public class StartTournamentSession implements UserSession {
    private static final String START = "start";
    private static final String CANCEL = "cancel";
    private static final String PAIRS = "pairs";
    private static final String TEAMS = "teams";
    private final TournamentService tournaments;
    private final UUID userId;
    private final UUID tournamentId;
    private final long telegramUserId;
    private final long chatId;
    private final boolean withMovement;
    private final String token = UUID.randomUUID().toString().substring(0, 8) + ":";
    private boolean completed;

    public StartTournamentSession(TournamentService tournaments, UUID userId, Update update, TelegramClient client) throws TelegramApiException {
        this.tournaments = tournaments;
        this.userId = userId;
        this.telegramUserId = TelegramUtils.getUser(update).getId();
        this.chatId = TelegramUtils.getChatId(update);
        TournamentStartOptionsDto options = tournaments.getStartOptions(userId);
        TournamentPlayers players = options.players();
        this.tournamentId = players.tournamentId();
        this.withMovement = options.withMovement();
        InlineKeyboardRow buttons = withMovement ? new InlineKeyboardRow(button("Парный", PAIRS), button("Командный", TEAMS))
                : new InlineKeyboardRow(button("Начать турнир", START), button("Отмена", CANCEL));
        InlineKeyboardMarkup keyboard = InlineKeyboardMarkup.builder().keyboardRow(buttons).build();
        String participants = "\nГотовых пар: " + players.pairs().size() + ". Игроков без пары: " + players.playersWithOutPair().size() + ".";
        String prompt = withMovement ? "Выберите движение и начните турнир." + participants + " Зарегистрировано команд: " + options.teams()
                + ".\nВ парное расписание входят готовые пары. В командное входят зарегистрированные команды. Отмена — /cancel."
                : "Начать текущий турнир?" + participants;
        client.execute(SendMessage.builder().chatId(chatId).text(prompt)
                .replyMarkup(keyboard).build());
    }

    private InlineKeyboardButton button(String text, String action) {
        return InlineKeyboardButton.builder().text(text).callbackData(token + action).build();
    }

    @Override
    public synchronized boolean handleMessage(Update update, TelegramClient client) {
        if (TelegramUtils.getUser(update).getId() != telegramUserId || TelegramUtils.getChatId(update) != chatId) return false;
        try {
            if (update.hasCallbackQuery()) {
                client.execute(AnswerCallbackQuery.builder().callbackQueryId(update.getCallbackQuery().getId()).build());
            }
            if (completed) {
                return true;
            }
            String action = update.hasCallbackQuery() ? update.getCallbackQuery().getData() : null;
            if ((token + CANCEL).equals(action)) {
                completed = true;
                TournamentMessages.send(client, chatId, "Запуск турнира отменён.");
                return true;
            }
            if (withMovement && (token + TEAMS).equals(action)) {
                TeamTournamentStartDto started = tournaments.startTeamTournament(userId, tournamentId);
                completed = true;
                TournamentMessages.teamMovementStarted(client, chatId, started);
                return true;
            }
            if (!(token + (withMovement ? PAIRS : START)).equals(action)) {
                TournamentMessages.send(client, chatId, "Используйте кнопки последней команды /starttournament или /cancel.");
                return false;
            }
            tournaments.startTournament(userId, tournamentId);
            completed = true;
            TournamentMessages.send(client, chatId, "Турнир начат.");
            return true;
        } catch (TelegramApiException e) {
            throw new RuntimeException(e);
        }
    }
}
