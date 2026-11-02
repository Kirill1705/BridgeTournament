package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.send.SendDocument;
import org.telegram.telegrambots.meta.api.objects.InputFile;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.board.BoardEntryStatus;
import thor.bridge_tournament.core.port.input.TournamentResultService;
import thor.bridge_tournament.presentation.html.HtmlProtocolCreator;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class GetTournamentProtocolsHandler implements CommandHandler {
    @Getter
    private final String name = "tournamentprotocols";
    private final TournamentResultService service;
    private final HtmlProtocolCreator creator;

    @Override
    public boolean canHandle(String command) {
        return name.equalsIgnoreCase(command);
    }

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) throws TelegramApiException {
        long chatId = TelegramUtils.getChatId(update);
        var protocols = service.getProtocols(userId).stream()
                .filter(protocol -> protocol.protocol().keySet().stream()
                        .anyMatch(entry -> entry.status() == BoardEntryStatus.APPROVED))
                .toList();
        if (protocols.isEmpty()) {
            TournamentMessages.send(client, chatId, "В вашем текущем турнире пока нет сдач с утверждёнными результатами для протокола.");
            return Optional.empty();
        }
        var file = creator.create(protocols);
        try {
            client.execute(SendDocument.builder().chatId(chatId)
                    .caption("Протоколы текущего турнира. Сдач: " + protocols.size())
                    .document(new InputFile(file, "tournament-protocols.html")).build());
        } finally {
            if (!file.delete()) {
                file.deleteOnExit();
            }
        }
        return Optional.empty();
    }

    @Override
    public String getDescription() {
        return "Протоколы сдач турнира";
    }
}
