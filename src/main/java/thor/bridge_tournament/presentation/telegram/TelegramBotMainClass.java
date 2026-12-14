package thor.bridge_tournament.presentation.telegram;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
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
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.presentation.telegram.exception.CommandNotFoundException;
import thor.bridge_tournament.presentation.telegram.exception.ExceptionHandler;
import thor.bridge_tournament.presentation.telegram.handler.MainCommandHandler;
import thor.bridge_tournament.presentation.telegram.handler.BoardEntryConfirmationHandler;
import thor.bridge_tournament.presentation.telegram.handler.TournamentCommandMenus;
import thor.bridge_tournament.presentation.telegram.handler.TournamentCommandMenus.MenuAction;
import thor.bridge_tournament.presentation.telegram.handler.TelegramPreSessionHandler;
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
    private static final Set<TelegramCommand> MENU_CHANGING_COMMANDS = Set.of(
            TelegramCommand.START, TelegramCommand.PROFILE, TelegramCommand.REGISTER_USER, TelegramCommand.LINK_TG,
            TelegramCommand.TOURNAMENT_SETTINGS, TelegramCommand.TOURNAMENT, TelegramCommand.PARTICIPATION,
            TelegramCommand.PLAYERS_BY_TD, TelegramCommand.MOVEMENT_BY_TD, TelegramCommand.TEAMS, TelegramCommand.TEAMS_BY_TD);

    private final String botToken;
    private final TelegramClient telegramClient;
    private final boolean telegramEnabled;

    private final MainCommandHandler handler;

    private final ExceptionHandler exceptionHandler;
    private final TelegramCommandMenu commandMenu;
    private final BoardEntryConfirmationHandler confirmationHandler;
    private final List<TelegramPreSessionHandler> preSessionHandlers;

    private final Map<SessionKey, UserSession> sessions = new ConcurrentHashMap<>();
    private final Set<SessionKey> menuChangingSessions = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean stopping = new AtomicBoolean();
    private final ExecutorService startupMenus = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("telegram-menu-startup").factory());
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

    public TelegramBotMainClass(@Value("${bot.token}") String botToken, MainCommandHandler handler, ExceptionHandler exceptionHandler,
                                TelegramCommandMenu commandMenu, TelegramClient telegramClient,
                                BoardEntryConfirmationHandler confirmationHandler) {
        this(botToken, handler, exceptionHandler, commandMenu, telegramClient, confirmationHandler, List.of());
    }

    public TelegramBotMainClass(@Value("${bot.token}") String botToken, MainCommandHandler handler, ExceptionHandler exceptionHandler,
                                TelegramCommandMenu commandMenu, TelegramClient telegramClient,
                                BoardEntryConfirmationHandler confirmationHandler, List<TelegramPreSessionHandler> preSessionHandlers) {
        this(botToken, handler, exceptionHandler, commandMenu, telegramClient, confirmationHandler, preSessionHandlers, true);
    }

    @Autowired
    public TelegramBotMainClass(@Value("${bot.token}") String botToken, MainCommandHandler handler, ExceptionHandler exceptionHandler,
                                TelegramCommandMenu commandMenu, TelegramClient telegramClient,
                                BoardEntryConfirmationHandler confirmationHandler, List<TelegramPreSessionHandler> preSessionHandlers,
                                @Value("${telegrambots.enabled:true}") boolean telegramEnabled) {
        this.handler = handler;
        this.botToken = botToken;
        this.telegramClient = telegramClient;
        this.telegramEnabled = telegramEnabled;
        this.exceptionHandler = exceptionHandler;
        this.commandMenu = commandMenu;
        this.confirmationHandler = confirmationHandler;
        this.preSessionHandlers = List.copyOf(preSessionHandlers);
        if (telegramEnabled) commandMenu.initialize(telegramClient, handler.getHandlers());
    }

    @EventListener(ApplicationReadyEvent.class)
    public void refreshMenusAfterStartup() {
        if (telegramEnabled && !stopping.get()) {
            startupMenus.execute(() -> commandMenu.refreshRegisteredUsers(telegramClient));
        }
    }

    @EventListener
    public void refreshAfterAccountChange(TelegramAccountTransferred change) {
        sessions.forEach((key, session) -> {
            if ((key.telegramUserId() == change.previousTelegramId() || key.telegramUserId() == change.newTelegramId())
                    && sessions.remove(key, session)) {
                session.cancel();
                menuChangingSessions.remove(key);
            }
        });
        if (telegramEnabled) {
            commandMenu.refreshAfterAccountChange(change.previousTelegramId(), change.newTelegramId(), change.username(), telegramClient);
        }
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
        for (TelegramPreSessionHandler extension : preSessionHandlers) {
            try {
                extension.observe(update, telegramClient);
            } catch (Exception error) {
                log.warn("Не удалось учесть входящее сообщение Telegram, updateId={}", update.getUpdateId(), error);
            }
        }
        for (TelegramPreSessionHandler extension : preSessionHandlers) {
            if (extension.canHandle(update)) {
                try {
                    extension.handle(update, telegramClient);
                } catch (Exception error) {
                    log.warn("Не удалось обработать независимый диалог Telegram, updateId={}", update.getUpdateId(), error);
                    sendMessage(TelegramUtils.getChatId(update), exceptionHandler.handle(error));
                }
                return;
            }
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
        if (TournamentCommandMenus.isMenuCallback(update)) {
            handleMenuCallback(update, sessionKey);
        } else if (text.isPresent() && text.get().startsWith("/")) {
            String command = text.get().substring(1);
            if (!handler.isAddressedToThisBot(command)) {
                return;
            }
            String name = command.strip().split("\\s+", 2)[0].split("@", 2)[0].toLowerCase(Locale.ROOT);
            boolean changesMenu = TelegramCommand.fromName(name).map(MENU_CHANGING_COMMANDS::contains).orElse(false);
            startSession(update, sessionKey, changesMenu, () -> handler.handle(update, telegramClient, command));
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

    private void handleMenuCallback(Update update, SessionKey sessionKey) {
        Optional<MenuAction> selected = handler.findMenuAction(update);
        try {
            AnswerCallbackQuery.AnswerCallbackQueryBuilder<?, ?> answer = AnswerCallbackQuery.builder()
                    .callbackQueryId(update.getCallbackQuery().getId());
            if (selected.isEmpty()) answer.text("Эта кнопка недоступна. Откройте меню заново.");
            telegramClient.execute(answer.build());
        } catch (TelegramApiException error) {
            log.debug("Не удалось подтвердить нажатие кнопки меню", error);
        }
        if (selected.isEmpty()) {
            TournamentCommandMenus.callbackCommand(update)
                    .ifPresent(command -> TelegramCommandLog.write(update, null, command.getName(), "unavailable", null));
            return;
        }
        MenuAction action = selected.get();
        startSession(update, sessionKey, MENU_CHANGING_COMMANDS.contains(action.command()),
                () -> handler.handleMenuAction(update, telegramClient, action));
    }

    private void startSession(Update update, SessionKey sessionKey, boolean changesMenu, SessionOpener opener) {
        commandMenu.refresh(update, telegramClient);
        try {
            UserSession previous = sessions.remove(sessionKey);
            if (previous instanceof AuditedSession audited) {
                audited.cancel(update);
            }
            menuChangingSessions.remove(sessionKey);
            Optional<UserSession> session = opener.open();
            session.ifPresent(userSession -> sessions.put(sessionKey, userSession));
            if (changesMenu && session.isPresent()) {
                menuChangingSessions.add(sessionKey);
            }
        } catch (CommandNotFoundException e) {
            sendUnknownCommandMessage(sessionKey.chatId(), e.getCommand());
        } catch (Exception e) {
            sendMessage(sessionKey.chatId(), exceptionHandler.handle(e));
            throw new RuntimeException(e);
        } finally {
            if (changesMenu && !sessions.containsKey(sessionKey)) {
                commandMenu.refreshAll(telegramClient);
            }
        }
    }

    @FunctionalInterface
    private interface SessionOpener {
        public Optional<UserSession> open() throws TelegramApiException;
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
        startupMenus.shutdownNow();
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
            if (TelegramCommand.BOARDS.matches(name)) return Optional.of(caption.strip());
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
