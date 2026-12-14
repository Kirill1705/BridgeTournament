package thor.bridge_tournament.presentation.telegram.handler;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.BoardDealService;
import thor.bridge_tournament.core.port.input.BoardDealService.TournamentDealClear;
import thor.bridge_tournament.core.port.input.BoardDealService.SharedDeal;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.CommandMenuSession;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class ClearTournamentDealsHandler implements CommandHandler {
    private final BoardDealService deals;

    @Override
    public TelegramCommand getCommand() {
        return TelegramCommand.CLEAR_TOURNAMENT_DEALS;
    }

    @Override
    public String getDescription() {
        return "Удалить все расклады";
    }

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) throws TelegramApiException {
        TournamentDealClear target = deals.prepareTournamentDealClear(userId);
        long chatId = TelegramUtils.getChatId(update);
        CommandMenuSession session = new CommandMenuSession(update, List.of(
                new CommandMenuSession.Choice("clear", getDescription(), activeClient -> {
                        int count = deals.clearTournamentDeals(userId, target);
                    TournamentMessages.send(activeClient, chatId, count == 0 ? "В турнире уже нет раскладов и минимаксов."
                            : "В турнире «" + target.tournamentName() + "» очищено сдач: " + count + ".");
                    return Optional.empty();
                })));
        String prompt = "Удалить все расклады и минимаксы турнира «" + target.tournamentName()
                + "»? Сдачи и записанные результаты сохранятся.";
        if (!target.sharedDeals().isEmpty()) {
            List<Integer> numbers = target.sharedDeals().stream().map(SharedDeal::boardNumber).sorted().limit(12).toList();
            prompt += "\nОбщие сдачи " + numbers + (target.sharedDeals().size() > numbers.size() ? " и другие" : "")
                    + ". Их расклады и минимаксы будут удалены и в других турнирах.";
        }
        session.send(client, prompt, true);
        return Optional.of(session);
    }
}
