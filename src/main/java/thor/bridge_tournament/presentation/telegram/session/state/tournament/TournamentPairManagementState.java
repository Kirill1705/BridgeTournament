package thor.bridge_tournament.presentation.telegram.session.state.tournament;

import lombok.RequiredArgsConstructor;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentPlayers;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.SessionWithState;

import java.util.List;
import java.util.UUID;

@RequiredArgsConstructor
public class TournamentPairManagementState extends TournamentUserSelectionState {
    private final TournamentService tournaments;
    private final UserService users;
    private final UUID directorId;
    private final UserLookupInput lookup = new UserLookupInput();

    @Override
    public void sendInfo(TelegramClient client, long chatId, TournamentUserSelectionData data) throws TelegramApiException {
        if (data.getAction() != TournamentUserSelectionData.Action.DIRECTOR_PAIR) {
            super.sendInfo(client, chatId, data);
            return;
        }
        String prompt = data.getSelected().isEmpty() ? "Укажите первого игрока новой пары."
                : "Первый игрок: " + TournamentMessages.user(data.getSelected().getFirst()) + ".\nУкажите второго игрока.";
        lookup.sendInfo(client, chatId, prompt);
    }

    @Override
    public boolean handle(Update update, TelegramClient client, SessionWithState<TournamentUserSelectionData> session) throws TelegramApiException {
        TournamentUserSelectionData data = session.getData();
        if (data.getAction() != TournamentUserSelectionData.Action.DIRECTOR_PAIR) {
            return super.handle(update, client, session);
        }
        if (data.isComplete()) {
            if (update.hasCallbackQuery()) {
                client.execute(AnswerCallbackQuery.builder().callbackQueryId(update.getCallbackQuery().getId()).build());
            }
            return true;
        }
        UserSelectionButtons.Selection selection = lookup.handle(update, client, users);
        if (selection.cancelled()) {
            data.setCancelled(true);
            return true;
        }
        UserDto selected = selection.user();
        if (selected == null) {
            return false;
        }
        long chatId = TelegramUtils.getChatId(update);
        if (data.getSelected().stream().anyMatch(user -> user.id().equals(selected.id()))) {
            TournamentMessages.send(client, chatId, "В паре должны быть два разных игрока. Укажите второго игрока.");
            return false;
        }
        TournamentPlayers participants = tournaments.getAllPlayers(directorId);
        if (participants.pairs().stream().anyMatch(pair -> pair.firstPlayer().id().equals(selected.id())
                || pair.secondPlayer().id().equals(selected.id()))) {
            TournamentMessages.send(client, chatId, "Этот игрок уже состоит в паре вашего турнира. Укажите другого игрока.");
            return false;
        }
        lookup.reset();
        data.getSelected().add(selected);
        return data.isComplete();
    }

    @Override
    protected List<UserDto> getCandidates(TournamentUserSelectionData data) {
        TournamentPlayers participants = tournaments.getAllPlayers(directorId);
        List<UserDto> candidates = data.getAction() == TournamentUserSelectionData.Action.DIRECTOR_PAIR
                ? TournamentMessages.sortedUsers(participants.playersWithOutPair()) : TournamentMessages.allPlayers(participants);
        return candidates.stream().filter(user -> data.getSelected().stream()
                .noneMatch(selected -> selected.id().equals(user.id()))).toList();
    }

    @Override
    protected TournamentUserSelectionState nextState() {
        return new TournamentPairManagementState(tournaments, users, directorId);
    }
}
