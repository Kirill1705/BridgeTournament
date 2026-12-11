package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.port.dto.UserTournamentContextDto;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.presentation.telegram.TelegramCommandMenu;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMenu;
import thor.bridge_tournament.presentation.telegram.session.UserSession;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor(onConstructor_ = @Autowired)
public class HelpCommandHandler implements CommandHandler {
    @Getter
    private final TelegramCommand command = TelegramCommand.HELP;

    private final List<CommandHandler> commands;
    private final UserIdentityService identities;

    public HelpCommandHandler(List<CommandHandler> commands) {
        this(commands, null);
    }

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient telegramClient, UUID userId) throws TelegramApiException {
        StringBuilder builder = new StringBuilder();
        List<TelegramCommand> available = availableCommands(update);
        for (CommandGroup group : CommandGroup.values()) {
            List<CommandHandler> grouped = commands.stream()
                    .filter(command -> !(command instanceof AdminCommandHandler))
                    .filter(command -> command.getCommand() != TelegramCommand.ADD_MY_MOVEMENT)
                    .filter(command -> !TournamentMenu.isSubcommand(command.getCommand()))
                    .filter(command -> identities == null || !TournamentMenu.isMenu(command.getCommand())
                            || available.contains(command.getCommand()))
                    .filter(command -> CommandGroup.of(command.getCommand()) == group)
                    .toList();
            if (grouped.isEmpty()) {
                continue;
            }
            if (!builder.isEmpty()) {
                builder.append("\n");
            }
            builder.append(group.getTitle()).append(":\n");
            for (CommandHandler command : grouped) {
                builder.append("/").append(command.getName()).append(" - ").append(command.getDescription()).append("\n");
            }
        }
        SendMessage message = SendMessage.builder()
                .chatId(TelegramUtils.getChatId(update))
                .text(builder.toString())
                .build();
        telegramClient.execute(message);
        return Optional.empty();
    }

    private List<TelegramCommand> availableCommands(Update update) {
        if (identities == null) {
            return List.of();
        }
        ExternalIdentity identity = new ExternalIdentity(IdentityProvider.TELEGRAM, TelegramUtils.getUser(update).getId().toString());
        UserTournamentContextDto context = identities.getTournamentContexts(List.of(identity))
                .getOrDefault(identity, UserTournamentContextDto.unregistered());
        return TelegramCommandMenu.commandNames(context);
    }

    @Override
    public String getDescription() {
        return "Список команд";
    }
}
