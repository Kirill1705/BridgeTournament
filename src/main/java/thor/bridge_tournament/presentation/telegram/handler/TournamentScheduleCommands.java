package thor.bridge_tournament.presentation.telegram.handler;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.TournamentScheduleService;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;
import thor.bridge_tournament.presentation.telegram.session.TournamentScheduleSession;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.Optional;
import java.util.UUID;

@Configuration(proxyBeanMethods = false)
public class TournamentScheduleCommands {
    @Bean
    public CommandHandler planMovement(TournamentScheduleService service) {
        return new Action(TelegramCommand.PLAN_MOVEMENT, "Запланировать движение", service);
    }

    @Bean
    public CommandHandler clearMovement(TournamentScheduleService service) {
        return new Action(TelegramCommand.CLEAR_MOVEMENT, "Удалить движение", service);
    }

    @Bean
    public CommandHandler addMeeting(TournamentScheduleService service) {
        return new Action(TelegramCommand.ADD_MEETING, "Добавить встречу", service);
    }

    @Bean
    public CommandHandler removeMeeting(TournamentScheduleService service) {
        return new Action(TelegramCommand.REMOVE_MEETING, "Удалить встречу", service);
    }

    @Bean
    public CommandHandler swapPairs(TournamentScheduleService service) {
        return new Action(TelegramCommand.SWAP_PAIRS, "Поменять пары местами", service);
    }

    @Bean
    public CommandHandler swapAxes(TournamentScheduleService service) {
        return new Action(TelegramCommand.SWAP_AXES, "Поменять оси", service);
    }

    @Bean
    public CommandHandler viewMeeting(TournamentScheduleService service) {
        return new ViewMeetingHandler(service);
    }

    private record Action(TelegramCommand command, String title, TournamentScheduleService service) implements CommandHandler {
        @Override
        public TelegramCommand getCommand() {
            return command;
        }

        @Override
        public String getDescription() {
            return title;
        }

        @Override
        public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) throws TelegramApiException {
            return TournamentScheduleSession.open(service, userId, command, update, client);
        }
    }
}
