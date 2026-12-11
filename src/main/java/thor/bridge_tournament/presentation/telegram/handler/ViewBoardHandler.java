package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.BoardProtocolService;
import thor.bridge_tournament.presentation.html.HtmlProtocolCreator;
import thor.bridge_tournament.presentation.telegram.BoardLookupMode;
import thor.bridge_tournament.presentation.telegram.BoardResultMessages;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;
import thor.bridge_tournament.presentation.telegram.session.UserSession;
import thor.bridge_tournament.presentation.telegram.session.ViewBoardSession;

import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class ViewBoardHandler implements BoardLookupHandler {
    @Getter private final TelegramCommand command = TelegramCommand.VIEW_BOARD;
    private final BoardProtocolService protocols;
    private final HtmlProtocolCreator protocolCreator;

    @Override
    public String getDescription() {
        return "Посмотреть сдачу";
    }

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId, BoardLookupMode mode)
            throws TelegramApiException {
        ViewBoardSession session = new ViewBoardSession(protocols, new BoardResultMessages(protocolCreator), userId, update, mode);
        session.sendBoardPrompt(client);
        return Optional.of(session);
    }
}
