package thor.bridge_tournament.presentation.telegram.handler;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.tournament.TournamentTeamDto;
import thor.bridge_tournament.core.port.input.TournamentTeamService;
import thor.bridge_tournament.core.port.input.TournamentTeamService.Role;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.TeamDissolutionSession;
import thor.bridge_tournament.presentation.telegram.session.TeamRegistrationSession;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.Optional;
import java.util.UUID;

@Configuration(proxyBeanMethods = false)
public class TournamentTeamCommands {
    @Bean
    public CommandHandler addTeam(TournamentTeamService service) {
        return new Handler(TelegramCommand.ADD_TEAM, "Записать свою команду",
                (update, client, userId) -> TeamRegistrationSession.open(service, userId, Role.PLAYER, update, client));
    }

    @Bean
    public CommandHandler addTeamByTd(TournamentTeamService service) {
        return new Handler(TelegramCommand.ADD_TEAM_BY_TD, "Записать команду",
                (update, client, userId) -> TeamRegistrationSession.open(service, userId, Role.DIRECTOR, update, client));
    }

    @Bean
    public CommandHandler leaveTeam(TournamentTeamService service) {
        return new Handler(TelegramCommand.LEAVE_TEAM, "Покинуть команду", (update, client, userId) -> {
            TournamentTeamDto team = service.leave(userId);
            TournamentMessages.send(client, TelegramUtils.getChatId(update), "Команда «" + team.name() + "» распущена.");
            return Optional.empty();
        });
    }

    @Bean
    public CommandHandler removeTeamByTd(TournamentTeamService service) {
        return new Handler(TelegramCommand.REMOVE_TEAM_BY_TD, "Распустить команду",
                (update, client, userId) -> TeamDissolutionSession.open(service, userId, update, client));
    }

    @FunctionalInterface
    private interface Action {
        Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) throws TelegramApiException;
    }

    private record Handler(TelegramCommand command, String description, Action action) implements CommandHandler {
        @Override
        public TelegramCommand getCommand() {
            return command;
        }

        @Override
        public String getDescription() {
            return description;
        }

        @Override
        public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) throws TelegramApiException {
            return action.handle(update, client, userId);
        }
    }
}
