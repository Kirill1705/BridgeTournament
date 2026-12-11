package thor.bridge_tournament.presentation.telegram.session;

import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.tournament.TournamentTeamDto;
import thor.bridge_tournament.core.port.input.TournamentTeamService;
import thor.bridge_tournament.core.port.input.TournamentTeamService.DissolutionOptions;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.state.tournament.SelectionButtons;

import java.util.Optional;
import java.util.UUID;

public class TeamDissolutionSession implements UserSession {
    private final TournamentTeamService service;
    private final UUID directorId;
    private final DissolutionOptions options;
    private final long telegramUserId;
    private final long chatId;
    private final SelectionButtons<TournamentTeamDto> buttons = new SelectionButtons<>(
            TournamentTeamDto::id, TeamRegistrationSession::teamLabel, "team");
    private boolean finished;

    private TeamDissolutionSession(TournamentTeamService service, UUID directorId, DissolutionOptions options, Update update) {
        this.service = service;
        this.directorId = directorId;
        this.options = options;
        this.telegramUserId = TelegramUtils.getUser(update).getId();
        this.chatId = TelegramUtils.getChatId(update);
    }

    public static Optional<UserSession> open(TournamentTeamService service, UUID directorId, Update update,
                                            TelegramClient client) throws TelegramApiException {
        DissolutionOptions options = service.dissolutionOptions(directorId);
        if (options.teams().isEmpty()) {
            TournamentMessages.send(client, TelegramUtils.getChatId(update), "В турнире пока нет команд.");
            return Optional.empty();
        }
        TeamDissolutionSession session = new TeamDissolutionSession(service, directorId, options, update);
        session.prompt(client);
        return Optional.of(session);
    }

    @Override
    public synchronized boolean handleMessage(Update update, TelegramClient client) {
        if (!buttons.handles(update) || TelegramUtils.getUser(update).getId() != telegramUserId
                || TelegramUtils.getChatId(update) != chatId) {
            return false;
        }
        try {
            SelectionButtons.Selection<TournamentTeamDto> choice = buttons.handle(update, client, options.teams());
            if (finished || choice.cancelled()) {
                return true;
            }
            if (choice.value() == null) {
                prompt(client);
                return false;
            }
            TournamentTeamDto removed = service.dissolve(directorId, options.tournamentId(), choice.value().id());
            finished = true;
            TournamentMessages.send(client, chatId, "Команда «" + removed.name() + "» распущена.");
            return true;
        } catch (TelegramApiException error) {
            throw new RuntimeException(error);
        }
    }

    private void prompt(TelegramClient client) throws TelegramApiException {
        String warning = options.teamMovement() ? TournamentMessages.TEAM_MOVEMENT_CHANGE_WARNING : "";
        buttons.sendInfo(client, chatId, warning + "Выберите команду, которую нужно распустить.", options.teams(), true);
    }
}
