package thor.bridge_tournament.presentation.telegram.handler;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.tournament.CurrentTournamentsDto;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.CommandMenuSession;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Configuration(proxyBeanMethods = false)
public class DetachTournamentCommands {
    @Bean
    public CommandHandler detachPlayerTournament(TournamentService tournaments) {
        return new DetachHandler(TelegramCommand.DETACH_PLAYER_TOURNAMENT, tournaments);
    }

    @Bean
    public CommandHandler detachDirectorTournament(TournamentService tournaments) {
        return new DetachHandler(TelegramCommand.DETACH_DIRECTOR_TOURNAMENT, tournaments);
    }

    private record DetachHandler(TelegramCommand command, TournamentService tournaments) implements CommandHandler {
        @Override
        public TelegramCommand getCommand() {
            return command;
        }

        @Override
        public String getDescription() {
            return "Отвязаться от турнира";
        }

        @Override
        public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) throws TelegramApiException {
            boolean director = command == TelegramCommand.DETACH_DIRECTOR_TOURNAMENT;
            String role = director ? "судьи" : "игрока";
            long chatId = TelegramUtils.getChatId(update);
            CurrentTournamentsDto current = tournaments.getCurrentTournaments(userId);
            CurrentTournamentsDto.TournamentDetails selection = director ? current.directorTournament() : current.playerTournament();
            if (selection == null) {
                TournamentMessages.send(client, chatId, "У вас нет текущего турнира " + role + ".");
                return Optional.empty();
            }
            UUID tournamentId = selection.tournament().id();
            CommandMenuSession session = new CommandMenuSession(update, List.of(
                    new CommandMenuSession.Choice("detach", "Отвязаться", activeClient -> {
                        boolean detached = director ? tournaments.detachDirector(userId, tournamentId)
                                : tournaments.detachPlayer(userId, tournamentId);
                        TournamentMessages.send(activeClient, chatId, detached ? "Привязка турнира " + role + " снята."
                                : "Текущий турнир изменился. Откройте меню заново.");
                        return Optional.empty();
                    })));
            session.send(client, "Отвязаться от турнира «" + selection.tournament().name() + "» в роли " + role
                    + "? Участие, судейские права и результаты сохранятся." + (director
                    ? " Привязку может восстановить другой активный судья до завершения турнира."
                    : " После отвязки этот турнир исчезнет из /current для вашей роли игрока."), true);
            return Optional.of(session);
        }
    }
}
