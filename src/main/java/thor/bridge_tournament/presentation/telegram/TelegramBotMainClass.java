package thor.bridge_tournament.presentation.telegram;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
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
import thor.bridge_tournament.presentation.telegram.session.AuditedSession;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.ExecutorService;

@Component
@Profile("!local-api")
@Slf4j
public class TelegramBotMainClass implements SpringLongPollingBot, LongPollingSingleThreadUpdateConsumer {
    private static final Set<TelegramCommand> MENU_CHANGING_COMMANDS = Set.of(TelegramCommand.START, TelegramCommand.REGISTER, TelegramCommand.REGISTER_USER, TelegramCommand.LINK_TG, TelegramCommand.CREATE, TelegramCommand.JOIN, TelegramCommand.JOIN_WITHOUT_PARTNER, TelegramCommand.LEAVE,
            TelegramCommand.ADD_TD, TelegramCommand.ADD_TOURNAMENT_PAIR, TelegramCommand.REMOVE_PLAYER, TelegramCommand.CHANGE_PLAYER, TelegramCommand.START_TOURNAMENT, TelegramCommand.PRELIMINARY_RESULTS, TelegramCommand.FINISH_TOURNAMENT,
            TelegramCommand.TOURNAMENT_SETTINGS, TelegramCommand.CANCEL_TOURNAMENT_START);

    private final String botToken;
    private final TelegramClient telegramClient;

    private final MainCommandHandler handler;

    private final ExceptionHandler exceptionHandler;
    private final TelegramCommandMenu commandMenu;
    private final BoardEntryConfirmationHandler confirmationHandler;

    private final Map<SessionKey, UserSession> sessions = new ConcurrentHashMap<>();
    private final Set<SessionKey> menuChangingSessions = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean stopping = new AtomicBoolean();
    private final ExecutorService handPhotos = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(8), Thread.ofPlatform().daemon().name("hand-photo-", 0).factory());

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
        if (stopping.get()) {
            return;
        }
        if (!update.hasMessage() && !update.hasCallbackQuery()) {
            return;
        }
        if (confirmationHandler != null && confirmationHandler.canHandle(update)) {
            try {
                confirmationHandler.handle(update, telegramClient);
            } catch (Exception e) {
                log.warn("Не удалось обработать подтверждение результата пользователем {}", TelegramUtils.getUser(update).getId(), e);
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
            boolean changesMenu = TelegramCommand.fromName(name).map(MENU_CHANGING_COMMANDS::contains).orElse(false);
            try {
                UserSession previous = sessions.remove(sessionKey);
                if (previous instanceof AuditedSession audited) {
                    audited.cancel(update);
                }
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
            if (session == null) return;
            if (session.useBackgroundWorker(update)) {
                try {
                    handPhotos.execute(() -> {
                        if (!stopping.get() && sessions.get(sessionKey) == session) {
                            handleSession(update, sessionKey, session, true);
                        }
                    });
                } catch (RejectedExecutionException error) {
                    if (!stopping.get()) {
                        log.warn("Hand photo update_id={} outcome=unavailable reason=queue_full", update.getUpdateId());
                        sendMessage(chatId, "Распознавание фото сейчас недоступно. Очередь занята. Введите карты текстом или повторите попытку позже.");
                    }
                }
            } else {
                handleSession(update, sessionKey, session, false);
            }
        }
        else {
            commandMenu.refresh(update, telegramClient);
            sendSessionNotFoundMessage(chatId);
        }
    }

    private void handleSession(Update update, SessionKey sessionKey, UserSession session, boolean background) {
        try {
            if (session.handleMessage(update, telegramClient) && sessions.remove(sessionKey, session)) {
                if (menuChangingSessions.remove(sessionKey)) {
                    commandMenu.refreshAll(telegramClient);
                }
            }
        } catch (Exception error) {
            if (sessions.get(sessionKey) == session) {
                if (menuChangingSessions.contains(sessionKey)) commandMenu.refreshAll(telegramClient);
                sendMessage(sessionKey.chatId(), exceptionHandler.handle(error));
            }
            if (!background) throw new RuntimeException(error);
            log.warn("Ошибка в фоновом диалоге пользователя {}", sessionKey.telegramUserId(), error);
        }
    }

    private record SessionKey(long chatId, long telegramUserId) {}

    @EventListener(ContextClosedEvent.class)
    public void notifyActiveSessionsBeforeShutdown() {
        if (!stopping.compareAndSet(false, true)) {
            return;
        }
        List<Long> chats = sessions.keySet().stream().map(SessionKey::chatId).distinct().toList();
        sessions.values().forEach(UserSession::cancel);
        handPhotos.shutdownNow();
        log.info("Bot stopping: active_sessions={} notification_chats={}", sessions.size(), chats.size());
        ExecutorService notifications = Executors.newVirtualThreadPerTaskExecutor();
        for (long chatId : chats) {
            notifications.submit(() -> {
                try {
                    sendMessage(chatId, "Бот останавливается. Текущий диалог будет прерван. "
                            + "После запуска бота повторите команду и введите несохранённые данные заново.");
                } catch (RuntimeException error) {
                    log.warn("Не удалось сообщить об остановке бота в чат {}", chatId, error);
                }
            });
        }
        notifications.shutdown();
        try {
            if (!notifications.awaitTermination(5, TimeUnit.SECONDS)) {
                log.warn("Время отправки уведомлений об остановке бота истекло");
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        } finally {
            notifications.shutdownNow();
            sessions.clear();
            menuChangingSessions.clear();
        }
    }

    private Optional<String> getText(Update update) {
        if (!update.hasMessage()) return Optional.empty();
        if (update.getMessage().getText() != null) return Optional.of(update.getMessage().getText().trim());
        String caption = update.getMessage().getCaption();
        if (update.getMessage().hasPhoto() && caption != null && caption.stripLeading().startsWith("/")) {
            String name = caption.strip().substring(1).split("[\\s@]", 2)[0];
            if (TelegramCommand.HAND.matches(name) || TelegramCommand.HAND_ID.matches(name)) return Optional.of(caption.strip());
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
