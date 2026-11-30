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
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.port.input.UserIdentityService;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class MainCommandHandler {
    private static final Set<TelegramCommand> PUBLIC_COMMANDS = Set.of(TelegramCommand.START, TelegramCommand.HELP,
            TelegramCommand.REGISTER, TelegramCommand.CANCEL, TelegramCommand.VIEW_BOARD);
    @Getter
    private final List<CommandHandler> handlers;
    private final UserIdentityService identityService;

    @Value("${bot.username:BridgeTournamentBot}")
    private String botUsername = "BridgeTournamentBot";

    public List<String> suggestCommands(String command) {
        return CommandSuggestions.find(command, handlers.stream().filter(handler -> !(handler instanceof AdminCommandHandler))
                .map(CommandHandler::getCommand).map(TelegramCommand::getName).toList());
    }

    public boolean isAddressedToThisBot(String command) {
        String name = command.strip().split("\\s+", 2)[0];
        int at = name.indexOf('@');
        return at < 0 || name.substring(at + 1).equalsIgnoreCase(botUsername);
    }

    public Optional<UserSession> handle(Update update, TelegramClient telegramClient, String command) throws CommandNotFoundException, TelegramApiException {
        if (!isAddressedToThisBot(command)) {
            return Optional.empty();
        }
        String name = command.strip().split("\\s+", 2)[0].split("@", 2)[0].toLowerCase(Locale.ROOT);
        TelegramCommandLog.write(update, null, name, "received", null);
        UUID userId = null;
        try {
            for (CommandHandler handler: handlers) {
                if (handler.canHandle(name)) {
                    boolean publicCommand = PUBLIC_COMMANDS.contains(handler.getCommand());
                    if (!(handler instanceof AdminCommandHandler) && (!publicCommand || handler.getCommand() == TelegramCommand.VIEW_BOARD
                            || TelegramUtils.getUser(update).getUserName() != null)) {
                        User sender = TelegramUtils.getUser(update);
                        Optional<UUID> resolvedId = identityService.resolve(
                                new ExternalIdentity(IdentityProvider.TELEGRAM, sender.getId().toString()), sender.getUserName());
                        if (resolvedId.isEmpty() && !publicCommand) {
                            telegramClient.execute(SendMessage.builder().chatId(TelegramUtils.getChatId(update))
                                    .text("Сначала зарегистрируйтесь с помощью /register: укажите имя, фамилию и разряд.").build());
                            TelegramCommandLog.write(update, null, name, "rejected_unregistered", null);
                            return Optional.empty();
                        }
                        userId = resolvedId.orElse(null);
                    }
                    Optional<UserSession> session = handler.handle(update, telegramClient, userId);
                    TelegramCommandLog.write(update, userId, name, session.isPresent() ? "dialog_started" : "handled", null);
                    UUID actorId = userId;
                    return session.map(value -> new AuditedSession(name, actorId, value));
                }
            }
            throw new CommandNotFoundException(command);
        } catch (RuntimeException | TelegramApiException error) {
            TelegramCommandLog.write(update, userId, name, TelegramCommandLog.failureOutcome(error), error);
            throw error;
        }
    }
}
