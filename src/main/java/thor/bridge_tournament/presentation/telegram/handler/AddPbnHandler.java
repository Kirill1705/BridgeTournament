package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.BoardDealService;
import thor.bridge_tournament.presentation.telegram.PbnFiles;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.AddPbnSession;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class AddPbnHandler implements CommandHandler {
    @Getter private final String name = "addpbn";
    private final BoardDealService service;
    private final PbnFiles files;

    @Override public boolean canHandle(String command) { return name.equalsIgnoreCase(command); }
    @Override public String getDescription() { return "Загрузить расклады из PBN"; }

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) {
        try {
            TournamentMessages.send(client, TelegramUtils.getChatId(update),
                    "Пришлите .pbn с раскладами и таблицами взяток для текущего турнира судьи. В FINISHED заполняются только отсутствующие данные. Отмена: /cancel.");
        } catch (org.telegram.telegrambots.meta.exceptions.TelegramApiException error) {
            throw new RuntimeException(error);
        }
        return Optional.of(new AddPbnSession(service, files, userId, TelegramUtils.getUser(update).getId(), TelegramUtils.getChatId(update)));
    }
}
