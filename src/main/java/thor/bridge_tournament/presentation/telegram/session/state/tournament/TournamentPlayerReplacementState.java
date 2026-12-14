package thor.bridge_tournament.presentation.telegram.session.state.tournament;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.core.service.access.OperationLogContext;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.SessionWithState;
import thor.bridge_tournament.presentation.telegram.session.state.SessionState;

import java.util.List;
import java.util.UUID;

@RequiredArgsConstructor
@Slf4j
public class TournamentPlayerReplacementState implements SessionState<TournamentUserSelectionData> {
    private final TournamentService tournaments;
    private final UserService users;
    private final UUID directorId;
    private final UserLookupInput lookup = new UserLookupInput();
    private List<UserDto> candidatesForReply;

    @Override
    public void sendInfo(TelegramClient client, long chatId, TournamentUserSelectionData data) throws TelegramApiException {
        if (data.getSelected().isEmpty()) {
            List<UserDto> candidates = candidatesForReply == null ? participants() : candidatesForReply;
            candidatesForReply = null;
            lookup.sendInfo(client, chatId, "Выберите игрока вашего турнира, которого нужно заменить.", candidates);
        } else {
            lookup.sendInfo(client, chatId, "Заменяемый игрок: " + TournamentMessages.user(data.getSelected().getFirst())
                    + ".\nУкажите нового игрока. Игрока без Telegram можно найти по фамилии.");
        }
    }

    @Override
    public boolean handle(Update update, TelegramClient client, SessionWithState<TournamentUserSelectionData> session) throws TelegramApiException {
        TournamentUserSelectionData data = session.getData();
        if (data.isComplete()) {
            lookup.handle(update, client, List.of());
            return true;
        }
        boolean selectingParticipant = data.getSelected().isEmpty();
        List<UserDto> candidates = selectingParticipant ? participants() : List.<UserDto>of();
        UserSelectionButtons.Selection selection = selectingParticipant ? lookup.handle(update, client, candidates)
                : lookup.handle(update, client, users, data.getRegistrationTournamentId());
        if (selection.cancelled()) {
            data.setCancelled(true);
            return true;
        }
        if (selection.user() == null) {
            if (update.hasMessage() && update.getMessage().hasText() && !update.getMessage().getText().isBlank()
                    && !lookup.hasMatches()) {
                log.info("tournament_replacement_player_not_found operation_id={} tournament_id={} actor_id={} step={} outgoing_player_id={} search_by={}",
                        MDC.get(OperationLogContext.ID), data.getRegistrationTournamentId(), directorId, selectingParticipant ? "outgoing" : "incoming",
                        selectingParticipant ? null : data.getSelected().getFirst().id(),
                        update.getMessage().getText().strip().startsWith("@") ? "username" : "surname");
            }
            candidatesForReply = candidates;
            return false;
        }
        log.info("tournament_replacement_player_selected operation_id={} tournament_id={} actor_id={} step={} player_id={}",
                MDC.get(OperationLogContext.ID), data.getRegistrationTournamentId(), directorId, selectingParticipant ? "outgoing" : "incoming",
                selection.user().id());
        data.getSelected().add(selection.user());
        lookup.reset();
        return data.isComplete();
    }

    private List<UserDto> participants() {
        return TournamentMessages.allPlayers(tournaments.getAllPlayers(directorId));
    }
}
