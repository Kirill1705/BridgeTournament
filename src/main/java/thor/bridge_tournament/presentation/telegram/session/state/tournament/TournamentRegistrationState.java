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
import thor.bridge_tournament.core.exception.TournamentNotFoundException;
import thor.bridge_tournament.core.port.dto.tournament.TournamentPlayers;
import thor.bridge_tournament.core.port.dto.tournament.TournamentSummaryDto;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.SessionWithState;
import thor.bridge_tournament.presentation.telegram.session.state.SessionState;
import thor.bridge_tournament.presentation.telegram.session.state.tournament.TournamentUserSelectionData.Action;

import java.util.UUID;
import java.util.List;

@RequiredArgsConstructor
public class TournamentRegistrationState implements SessionState<TournamentUserSelectionData> {
    private final TournamentService tournaments;
    private final UserService users;
    private final UserLookupInput lookup = new UserLookupInput();
    private final SelectionButtons<TournamentSummaryDto> tournamentButtons = new SelectionButtons<>(
            TournamentSummaryDto::id, tournament -> TournamentMessages.shorten(tournament.name(), 60), "tournament");
    private List<TournamentSummaryDto> recentTournaments;
    private final String registerPartnerCallback = "register-partner:" + UUID.randomUUID();

    @Override
    public void sendInfo(TelegramClient client, long chatId, TournamentUserSelectionData data) throws TelegramApiException {
        if (!data.hasTournament()) {
            if (recentTournaments == null) recentTournaments = tournaments.getRecentTournaments();
            if (!recentTournaments.isEmpty() && !lookup.hasMatches()) {
                tournamentButtons.sendInfo(client, chatId, "Выберите турнир из созданных за последний час"
                        + " или укажите его создателя или судью.\n" + UserLookupInput.INPUT_HINT, recentTournaments);
                return;
            }
        }
        String prompt = !data.hasTournament()
                ? "Укажите создателя или судью турнира, в который хотите записаться."
                : (data.getTournament() != null ? "Турнир: «" + data.getTournament().name() + "»"
                : "Судья: " + TournamentMessages.user(data.getDirector()))
                + ".\nУкажите партнёра. Первым игроком пары будете вы.";
        if (!data.hasTournament() && recentTournaments.isEmpty()) prompt += "\nЗа последний час турниры не создавались.";
        if (data.getAction() == Action.PAIR && data.hasTournament() && !lookup.hasMatches()) {
            client.execute(SendMessage.builder().chatId(chatId)
                    .text(prompt + "\n" + UserLookupInput.INPUT_HINT + "\nЗарегистрировать партнёра самостоятельно?\nОтмена: /cancel.")
                    .replyMarkup(InlineKeyboardMarkup.builder().keyboardRow(new InlineKeyboardRow(InlineKeyboardButton.builder()
                            .text("Зарегистрировать").callbackData(registerPartnerCallback).build())).build()).build());
            return;
        }
        lookup.sendInfo(client, chatId, prompt);
    }

    @Override
    public boolean handle(Update update, TelegramClient client, SessionWithState<TournamentUserSelectionData> session) throws TelegramApiException {
        TournamentUserSelectionData data = session.getData();
        if (data.isComplete()) {
            if (update.hasCallbackQuery()) {
                client.execute(AnswerCallbackQuery.builder().callbackQueryId(update.getCallbackQuery().getId()).build());
            }
            return true;
        }
        if (data.getAction() == Action.PAIR && data.hasTournament() && update.hasCallbackQuery()
                && registerPartnerCallback.equals(update.getCallbackQuery().getData())) {
            client.execute(AnswerCallbackQuery.builder().callbackQueryId(update.getCallbackQuery().getId()).build());
            session.updateState(new RegisterPartnerState(update, client, data));
            return false;
        }
        if (!data.hasTournament() && tournamentButtons.handles(update)) {
            SelectionButtons.Selection<TournamentSummaryDto> selection = tournamentButtons.handle(update, client, recentTournaments);
            if (selection.cancelled()) {
                data.setCancelled(true);
                return true;
            }
            if (selection.value() == null) return false;
            TournamentPlayers participants = tournaments.getRegistrationPlayers(selection.value().id());
            if (!checkInitiator(participants, selection.value().id(), data, client, TelegramUtils.getChatId(update))) {
                return data.isBindingRestored();
            }
            data.setTournament(selection.value());
            data.setRegistrationTournamentId(selection.value().id());
            lookup.reset();
            return data.isComplete();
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
        UUID initiatorId = data.getSelected().getFirst().id();
        boolean selectingDirector = !data.hasTournament();
        if (!selectingDirector && selected.id().equals(initiatorId)) {
            TournamentMessages.send(client, chatId, "Нельзя составить пару с самим собой. Укажите другого партнёра.");
            return false;
        }
        TournamentPlayers participants;
        try {
            participants = data.getTournament() != null ? tournaments.getRegistrationPlayers(data.getTournament().id())
                    : tournaments.getAllPlayers(selectingDirector ? selected.id() : data.getDirector().id());
        } catch (TournamentNotFoundException e) {
            data.setDirector(null);
            lookup.reset();
            TournamentMessages.send(client, chatId, "У указанного пользователя нет текущего турнира в роли судьи. Укажите другого судью или создателя турнира.");
            return false;
        }
        if (!checkInitiator(participants, participants.tournamentId(), data, client, chatId)) return data.isBindingRestored();
        if (selectingDirector) {
            data.setDirector(selected);
            data.setRegistrationTournamentId(participants.tournamentId());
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

    private boolean checkInitiator(TournamentPlayers participants, UUID tournamentId, TournamentUserSelectionData data,
                                   TelegramClient client, long chatId) throws TelegramApiException {
        UUID initiatorId = data.getSelected().getFirst().id();
        boolean paired = isPaired(participants, initiatorId);
        boolean waiting = participants.playersWithOutPair().stream().anyMatch(user -> user.id().equals(initiatorId));
        if (!paired && !waiting) return true;
        if (tournamentId != null && tournaments.restorePlayerBinding(tournamentId, initiatorId)) {
            data.setBindingRestored(true);
        } else {
            if (!paired && data.getAction() == Action.PAIR) return true;
            TournamentMessages.send(client, chatId, paired ? "Вы уже состоите в паре этого турнира. Повторная запись не нужна."
                    : "Вы уже записаны в этот турнир без пары. Чтобы записаться с партнёром, откройте /participation и выберите «Записаться парой».");
        }
        return false;
    }

    private boolean isPaired(TournamentPlayers participants, UUID userId) {
        return participants.pairs().stream().anyMatch(pair -> pair.firstPlayer().id().equals(userId)
                || pair.secondPlayer().id().equals(userId));
    }
}
