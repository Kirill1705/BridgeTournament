package thor.bridge_tournament.presentation.telegram.session;

import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.input.TournamentResultService;
import thor.bridge_tournament.presentation.telegram.PersonalResultsMessages;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.state.tournament.UserLookupInput;

import java.util.List;
import java.util.UUID;

public class GetPersonalResultsByTdSession implements UserSession {
    private final TournamentResultService results;
    private final PersonalResultsMessages messages;
    private final UUID tdId;
    private final long telegramUserId;
    private final long chatId;
    private final List<UserDto> candidates;
    private final UserLookupInput lookup = new UserLookupInput();
    private boolean completed;

    public GetPersonalResultsByTdSession(TournamentResultService results, PersonalResultsMessages messages, UUID tdId,
                                         Update update, List<UserDto> candidates) {
        this.results = results;
        this.messages = messages;
        this.tdId = tdId;
        this.telegramUserId = TelegramUtils.getUser(update).getId();
        this.chatId = TelegramUtils.getChatId(update);
        this.candidates = List.copyOf(candidates);
    }

    public void sendInfo(TelegramClient client) throws TelegramApiException {
        lookup.sendInfo(client, chatId, "Выберите игрока вашего турнира для персональных результатов его пары.", candidates);
    }

    @Override
    public boolean handleMessage(Update update, TelegramClient client) {
        if (TelegramUtils.getUser(update).getId() != telegramUserId || TelegramUtils.getChatId(update) != chatId) return false;
        if (completed) return true;
        try {
            var selected = lookup.handle(update, client, candidates);
            if (selected.cancelled()) {
                TournamentMessages.send(client, chatId, "Действие отменено.");
                completed = true;
            } else if (selected.user() != null) {
                messages.send(client, chatId, results.getPersonalResultsByTd(tdId, selected.user().id()));
                completed = true;
            } else {
                sendInfo(client);
            }
            return completed;
        } catch (TelegramApiException error) {
            throw new RuntimeException(error);
        }
    }
}
