package thor.bridge_tournament.presentation.telegram.session.state.tournament;

import lombok.RequiredArgsConstructor;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentPlayers;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.TournamentService.PlayerRemoval;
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
    private final String registerPlayerCallback = RegisterPartnerState.newCallback();
    private String removalToken;

    @Override
    public void sendInfo(TelegramClient client, long chatId, TournamentUserSelectionData data) throws TelegramApiException {
        if (removalToken != null) {
            sendRemovalWarning(client, chatId, data.getPlayerRemoval());
            return;
        }
        if (data.getAction() != TournamentUserSelectionData.Action.DIRECTOR_PAIR) {
            super.sendInfo(client, chatId, data);
            return;
        }
        String prompt = data.getSelected().isEmpty() ? "Укажите первого игрока новой пары."
                : "Первый игрок: " + TournamentMessages.user(data.getSelected().getFirst()) + ".\nУкажите второго игрока.";
        lookup.sendRegistrationInfo(client, chatId, prompt + "\nНовый профиль будет доступен только в этом турнире.",
                registerPlayerCallback);
    }

    @Override
    public boolean handle(Update update, TelegramClient client, SessionWithState<TournamentUserSelectionData> session) throws TelegramApiException {
        TournamentUserSelectionData data = session.getData();
        if (data.getAction() == TournamentUserSelectionData.Action.REMOVE_PLAYER) {
            return handleRemoval(update, client, session, data);
        }
        if (data.isComplete()) {
            if (update.hasCallbackQuery()) {
                client.execute(AnswerCallbackQuery.builder().callbackQueryId(update.getCallbackQuery().getId()).build());
            }
            return true;
        }
        if (update.hasCallbackQuery() && registerPlayerCallback.equals(update.getCallbackQuery().getData())) {
            client.execute(AnswerCallbackQuery.builder().callbackQueryId(update.getCallbackQuery().getId()).build());
            session.updateState(new RegisterPartnerState(update, client, data.getSelected()::add, nextState()));
            return false;
        }
        UserSelectionButtons.Selection selection = lookup.handle(update, client, users, data.getRegistrationTournamentId());
        if (selection.cancelled()) {
            data.setCancelled(true);
            return true;
        }
        UserDto selected = selection.user();
        if (selected == null) {
            return false;
        }
        long chatId = TelegramUtils.getChatId(update);
        if (data.getSelected().stream().anyMatch(user -> selected.id().equals(user.id()))) {
            TournamentMessages.send(client, chatId, "В паре должны быть два разных игрока. Укажите второго игрока.");
            return false;
        }
        TournamentPlayers participants = tournaments.getAllPlayers(directorId);
        if (participants.pairs().stream().anyMatch(pair -> pair.firstPlayer().id().equals(selected.id())
                || pair.secondPlayer().id().equals(selected.id()))) {
            TournamentMessages.send(client, chatId, "Этот игрок уже состоит в паре вашего турнира. Укажите другого игрока.");
            return false;
        }
        data.getSelected().add(selected);
        if (data.isComplete()) return true;
        session.updateState(nextState());
        return false;
    }

    private boolean handleRemoval(Update update, TelegramClient client, SessionWithState<TournamentUserSelectionData> session,
                                  TournamentUserSelectionData data) throws TelegramApiException {
        if (removalToken != null) {
            if (!update.hasCallbackQuery()) return false;
            String selected = update.getCallbackQuery().getData();
            boolean cancel = (removalToken + "cancel").equals(selected);
            if (!cancel && !(removalToken + "confirm").equals(selected)) return false;
            client.execute(AnswerCallbackQuery.builder().callbackQueryId(update.getCallbackQuery().getId()).build());
            data.setCancelled(cancel);
            return true;
        }
        if (!super.handle(update, client, session)) return false;
        if (data.isCancelled() || data.getPlayerRemoval() != null) return true;
        PlayerRemoval removal = tournaments.previewPlayerRemoval(directorId, data.getSelected().getFirst().id());
        data.setPlayerRemoval(removal);
        if (removal.unplayed().isEmpty()) return true;
        removalToken = "remove-player:" + UUID.randomUUID() + ":";
        return false;
    }

    private void sendRemovalWarning(TelegramClient client, long chatId, PlayerRemoval removal) throws TelegramApiException {
        InlineKeyboardRow buttons = new InlineKeyboardRow(
                InlineKeyboardButton.builder().text("Удалить пару").callbackData(removalToken + "confirm").build(),
                InlineKeyboardButton.builder().text("Отмена").callbackData(removalToken + "cancel").build());
        client.execute(SendMessage.builder().chatId(chatId)
                .text("Удалить пару " + PairSelectionInput.label(removal.pair()) + "?\n"
                        + "Из расписания будут удалены назначения пары без результата. Назначений к удалению: " + removal.unplayed().size() + ".")
                .replyMarkup(InlineKeyboardMarkup.builder().keyboard(List.of(buttons)).build()).build());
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
