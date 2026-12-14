package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.presentation.telegram.exception.CommandNotFoundException;
import thor.bridge_tournament.presentation.telegram.session.UserSession;
import thor.bridge_tournament.presentation.telegram.session.AuditedSession;
import thor.bridge_tournament.presentation.telegram.TelegramCommandLog;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.CommandSuggestions;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;
import thor.bridge_tournament.presentation.telegram.TournamentMenu;
import thor.bridge_tournament.presentation.telegram.handler.TournamentCommandMenus.MenuAction;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.core.service.access.OperationLogContext;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class MainCommandHandler {
    private static final Set<TelegramCommand> PUBLIC_COMMANDS = Set.of(TelegramCommand.START, TelegramCommand.HELP,
            TelegramCommand.PROFILE, TelegramCommand.CANCEL, TelegramCommand.BOARDS, TelegramCommand.CURRENT);
    private static final Set<TelegramCommand> PUBLIC_COMMANDS_USING_IDENTITY = Set.of(
            TelegramCommand.BOARDS, TelegramCommand.CURRENT, TelegramCommand.PROFILE);
    @Getter
    private final List<CommandHandler> handlers;
    private final UserIdentityService identityService;

    @Value("${bot.username:BridgeTournamentBot}")
    private String botUsername = "BridgeTournamentBot";

    public List<String> suggestCommands(String command) {
        return CommandSuggestions.find(command, handlers.stream().filter(handler -> !(handler instanceof AdminCommandHandler))
                .map(CommandHandler::getCommand)
                .filter(name -> name != TelegramCommand.ADD_MY_MOVEMENT && !TournamentMenu.isSubcommand(name))
                .map(TelegramCommand::getName).toList());
    }

    public boolean isAddressedToThisBot(String command) {
        String name = command.strip().split("\\s+", 2)[0];
        int at = name.indexOf('@');
        return at < 0 || name.substring(at + 1).equalsIgnoreCase(botUsername);
    }

    public Optional<MenuAction> findMenuAction(Update update) {
        if (!TournamentCommandMenus.isMenuCallback(update)) return Optional.empty();
        for (CommandHandler handler : handlers) {
            if (handler instanceof TournamentCommandMenus.MenuHandler menu) {
                Optional<MenuAction> action = menu.findMenuAction(update);
                if (action.isPresent()) return action;
            }
        }
        return Optional.empty();
    }

    public Optional<UserSession> handleMenuAction(Update update, TelegramClient client, MenuAction action) throws TelegramApiException {
        String command = action.actionName();
        UUID userId = action.userId();
        String operationId = UUID.randomUUID().toString();
        try (OperationLogContext.Scope scope = OperationLogContext.open(OperationLogContext.TELEGRAM, operationId)) {
            TelegramCommandLog.write(update, userId, command, "received", null);
            try {
                Optional<UserSession> session = action.action().open(client);
                TelegramCommandLog.write(update, userId, command, session.isPresent() ? "dialog_started" : "handled", null);
                return session.map(value -> new AuditedSession(command, userId, value, operationId));
            } catch (RuntimeException | TelegramApiException error) {
                TelegramCommandLog.write(update, userId, command, TelegramCommandLog.failureOutcome(error), error);
                throw error;
            }
        }
    }

    public Optional<UserSession> handle(Update update, TelegramClient telegramClient, String command) throws CommandNotFoundException, TelegramApiException {
        if (!isAddressedToThisBot(command)) {
            return Optional.empty();
        }
        String name = command.strip().split("\\s+", 2)[0].split("@", 2)[0].toLowerCase(Locale.ROOT);
        String operationId = UUID.randomUUID().toString();
        try (OperationLogContext.Scope scope = OperationLogContext.open(OperationLogContext.TELEGRAM, operationId)) {
            return handleCommand(update, telegramClient, command, name, operationId);
        }
    }

    private Optional<UserSession> handleCommand(Update update, TelegramClient telegramClient, String command, String name,
                                                String operationId) throws CommandNotFoundException, TelegramApiException {
        TelegramCommandLog.write(update, null, name, "received", null);
        UUID userId = null;
        try {
            for (CommandHandler handler: handlers) {
                if (handler.canHandle(name) && !TournamentMenu.isSubcommand(handler.getCommand())) {
                    TelegramCommand matched = handler.getCommand();
                    boolean publicCommand = PUBLIC_COMMANDS.contains(matched);
                    if (!(handler instanceof AdminCommandHandler) && (!publicCommand || PUBLIC_COMMANDS_USING_IDENTITY.contains(matched)
                            || TelegramUtils.getUser(update).getUserName() != null)) {
                        User sender = TelegramUtils.getUser(update);
                        Optional<UUID> resolvedId = identityService.resolve(
                                new ExternalIdentity(IdentityProvider.TELEGRAM, sender.getId().toString()), sender.getUserName());
                        if (resolvedId.isEmpty() && !publicCommand) {
                            telegramClient.execute(SendMessage.builder().chatId(TelegramUtils.getChatId(update))
                                    .text("В /profile выберите «Зарегистрироваться» и укажите имя, фамилию и разряд.").build());
                            TelegramCommandLog.write(update, null, name, "rejected_unregistered", null);
                            return Optional.empty();
                        }
                        userId = resolvedId.orElse(null);
                    }
                    Optional<UserSession> session = handler.handle(update, telegramClient, userId);
                    TelegramCommandLog.write(update, userId, name, session.isPresent() ? "dialog_started" : "handled", null);
                    UUID actorId = userId;
                    return session.map(value -> new AuditedSession(name, actorId, value, operationId));
                }
            }
            throw new CommandNotFoundException(command);
        } catch (RuntimeException | TelegramApiException error) {
            TelegramCommandLog.write(update, userId, name, TelegramCommandLog.failureOutcome(error), error);
            throw error;
        }
    }
}
