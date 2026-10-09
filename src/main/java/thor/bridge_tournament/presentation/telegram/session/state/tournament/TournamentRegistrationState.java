package thor.bridge_tournament.presentation.telegram.session.state.tournament;

import lombok.RequiredArgsConstructor;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.exception.TournamentNotFoundException;
import thor.bridge_tournament.core.port.dto.tournament.TournamentPlayers;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.SessionWithState;
import thor.bridge_tournament.presentation.telegram.session.state.SessionState;
import thor.bridge_tournament.presentation.telegram.session.state.tournament.TournamentUserSelectionData.Action;

import java.util.UUID;

@RequiredArgsConstructor
public class TournamentRegistrationState implements SessionState<TournamentUserSelectionData> {
    private final TournamentService tournaments;
    private final UserService users;
    private final UserLookupInput lookup = new UserLookupInput();

    @Override
    public void sendInfo(TelegramClient client, long chatId, TournamentUserSelectionData data) throws TelegramApiException {
        String prompt = data.getDirector() == null
                ? "Укажите создателя или судью турнира, в который хотите записаться."
                : "Судья: " + TournamentMessages.user(data.getDirector())
                + ".\nУкажите партнёра. Первым игроком пары будете вы.";
        lookup.sendInfo(client, chatId, prompt);
    }

    @Override
    public boolean handle(Update update, TelegramClient client, SessionWithState<TournamentUserSelectionData> session) throws TelegramApiException {
        var data = session.getData();
        if (data.isComplete()) {
            if (update.hasCallbackQuery()) {
                client.execute(AnswerCallbackQuery.builder().callbackQueryId(update.getCallbackQuery().getId()).build());
            }
            return true;
        }
        var selection = lookup.handle(update, client, users);
        if (selection.cancelled()) {
            data.setCancelled(true);
            return true;
        }
        var selected = selection.user();
        if (selected == null) {
            return false;
        }
        long chatId = TelegramUtils.getChatId(update);
        UUID initiatorId = data.getSelected().getFirst().id();
        boolean selectingDirector = data.getDirector() == null;
        if (!selectingDirector && selected.id().equals(initiatorId)) {
            TournamentMessages.send(client, chatId, "Нельзя составить пару с самим собой. Укажите другого партнёра.");
            return false;
        }
        TournamentPlayers participants;
        try {
            participants = tournaments.getAllPlayers(selectingDirector ? selected.id() : data.getDirector().id());
        } catch (TournamentNotFoundException e) {
            data.setDirector(null);
            lookup.reset();
            TournamentMessages.send(client, chatId, "У указанного пользователя нет текущего турнира в роли судьи. Укажите другого судью или создателя турнира.");
            return false;
        }
        if (isPaired(participants, initiatorId)) {
            TournamentMessages.send(client, chatId, "Вы уже состоите в паре этого турнира. Повторная запись не нужна.");
            return false;
        }
        if (data.getAction() == Action.PLAYER && participants.playersWithOutPair().stream().anyMatch(user -> user.id().equals(initiatorId))) {
            TournamentMessages.send(client, chatId, "Вы уже записаны в этот турнир без пары. Чтобы записаться с партнёром, используйте /addpair.");
            return false;
        }
        if (selectingDirector) {
            data.setDirector(selected);
        } else {
            if (isPaired(participants, selected.id())) {
                TournamentMessages.send(client, chatId, "Этот партнёр уже состоит в паре турнира. Укажите другого партнёра.");
                return false;
            }
            data.getSelected().add(selected);
        }
        lookup.reset();
        return data.isComplete();
    }

    private boolean isPaired(TournamentPlayers participants, UUID userId) {
        return participants.pairs().stream().anyMatch(pair -> pair.firstPlayer().id().equals(userId)
                || pair.secondPlayer().id().equals(userId));
    }
}
