package thor.bridge_tournament.presentation.telegram;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient;
import org.telegram.telegrambots.longpolling.interfaces.LongPollingUpdateConsumer;
import org.telegram.telegrambots.longpolling.starter.SpringLongPollingBot;
import org.telegram.telegrambots.longpolling.util.LongPollingSingleThreadUpdateConsumer;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.presentation.telegram.exception.CommandNotFoundException;
import thor.bridge_tournament.presentation.telegram.exception.ExceptionHandler;
import thor.bridge_tournament.presentation.telegram.handler.MainCommandHandler;
import thor.bridge_tournament.presentation.telegram.handler.BoardEntryConfirmationHandler;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class TelegramBotMainClass implements SpringLongPollingBot, LongPollingSingleThreadUpdateConsumer {
    private static final Set<String> MENU_CHANGING_COMMANDS = Set.of("register", "create", "join", "joinwithoutpartner",
            "addtd", "addtournamentpair", "removeplayer", "starttournament", "preliminaryresults", "finishtournament");

    private final String botToken;
    private final TelegramClient telegramClient;

    private final MainCommandHandler handler;

    private final ExceptionHandler exceptionHandler;
    private final TelegramCommandMenu commandMenu;
    private final BoardEntryConfirmationHandler confirmationHandler;

    private final Map<SessionKey, UserSession> sessions = new ConcurrentHashMap<>();
    private final Set<SessionKey> menuChangingSessions = ConcurrentHashMap.newKeySet();

    public TelegramBotMainClass(@Value("${bot.token}") String botToken, MainCommandHandler handler, ExceptionHandler exceptionHandler,
                                TelegramCommandMenu commandMenu) {
        this(botToken, handler, exceptionHandler, commandMenu, new OkHttpTelegramClient(botToken));
    }

    public TelegramBotMainClass(@Value("${bot.token}") String botToken, MainCommandHandler handler, ExceptionHandler exceptionHandler,
                                TelegramCommandMenu commandMenu, TelegramClient telegramClient) {
        this(botToken, handler, exceptionHandler, commandMenu, telegramClient, null);
    }

    @Autowired
    public TelegramBotMainClass(@Value("${bot.token}") String botToken, MainCommandHandler handler, ExceptionHandler exceptionHandler,
                                TelegramCommandMenu commandMenu, TelegramClient telegramClient,
                                BoardEntryConfirmationHandler confirmationHandler) {
        this.handler = handler;
        this.botToken = botToken;
        this.telegramClient = telegramClient;
        this.exceptionHandler = exceptionHandler;
        this.commandMenu = commandMenu;
        this.confirmationHandler = confirmationHandler;
        commandMenu.initialize(telegramClient, handler.getHandlers());
    }

    @Override
    public String getBotToken() {
        return botToken;
    }

    @Override
    public LongPollingUpdateConsumer getUpdatesConsumer() {
        return this;
    }

    @Override
    public void consume(Update update) {
        if (!update.hasMessage() && !update.hasCallbackQuery()) {
            return;
        }
        if (confirmationHandler != null && confirmationHandler.canHandle(update)) {
            try {
                confirmationHandler.handle(update, telegramClient);
            } catch (Exception e) {
                sendMessage(TelegramUtils.getChatId(update), exceptionHandler.handle(e));
            }
            return;
        }
        Optional<String> text = getText(update);
        long chatId = TelegramUtils.getChatId(update);
        SessionKey sessionKey = new SessionKey(chatId, TelegramUtils.getUser(update).getId());
        if (text.isPresent() && text.get().startsWith("/")) {
            String command = text.get().substring(1);
            if (!handler.isAddressedToThisBot(command)) {
                return;
            }
            commandMenu.refresh(update, telegramClient);
            String name = command.strip().split("\\s+", 2)[0].split("@", 2)[0].toLowerCase(Locale.ROOT);
            boolean changesMenu = MENU_CHANGING_COMMANDS.contains(name);
            try {
                sessions.remove(sessionKey);
                menuChangingSessions.remove(sessionKey);
                Optional<UserSession> session = handler.handle(update, telegramClient, command);
                session.ifPresent(userSession -> sessions.put(sessionKey, userSession));
                if (changesMenu && session.isPresent()) {
                    menuChangingSessions.add(sessionKey);
                }
            } catch (CommandNotFoundException e) {
                sendUnknownCommandMessage(chatId, e.getCommand());
            }
            catch (Exception e) {
                sendMessage(chatId, exceptionHandler.handle(e));
                throw new RuntimeException(e);
            } finally {
                if (changesMenu && !sessions.containsKey(sessionKey)) {
                    commandMenu.refreshAll(telegramClient);
                }
            }
        }
        else if (sessions.containsKey(sessionKey)) {
            commandMenu.refresh(update, telegramClient);
            UserSession session = sessions.get(sessionKey);
            try {
                if (session.handleMessage(update, telegramClient)) {
                    sessions.remove(sessionKey);
                    if (menuChangingSessions.remove(sessionKey)) {
                        commandMenu.refreshAll(telegramClient);
                    }
                }
            } catch (Exception e) {
                if (menuChangingSessions.contains(sessionKey)) {
                    commandMenu.refreshAll(telegramClient);
                }
                sendMessage(chatId, exceptionHandler.handle(e));
                throw new RuntimeException(e);
            }
        }
        else {
            commandMenu.refresh(update, telegramClient);
            sendSessionNotFoundMessage(chatId);
        }
    }

    private record SessionKey(long chatId, long telegramUserId) {}

    private Optional<String> getText(Update update) {
        if (update.hasMessage() && update.getMessage().getText() != null) {
            return Optional.of(update.getMessage().getText().trim());
        }
        return Optional.empty();
    }

    private void sendUnknownCommandMessage(long chatId, String command) {
        List<String> suggestions = handler.suggestCommands(command);
        String text = "Такой команды не существует (пока что)";
        if (!suggestions.isEmpty()) {
            text += "\nВозможно, вы имели в виду:\n/" + String.join("\n/", suggestions);
        }
        SendMessage message = SendMessage.builder()
                .chatId(chatId)
                .text(text)
                .build();
        executeMessage(message);
    }

    private void sendSessionNotFoundMessage(long chatId) {
        SendMessage message = SendMessage.builder()
                .chatId(chatId)
                .text("Сначала используете команду (напишите /имя_команды)")
                .build();
        executeMessage(message);
    }

    private void sendMessage(long chatId, String text) {
        SendMessage message = SendMessage.builder()
                .chatId(chatId)
                .text(text)
                .build();
        executeMessage(message);
    }

    private void executeMessage(SendMessage message) {
        try {
            telegramClient.execute(message);
        } catch (TelegramApiException e) {
            throw new RuntimeException(e);
        }
    }
}
