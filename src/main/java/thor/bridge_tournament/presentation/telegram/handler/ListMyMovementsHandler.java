package thor.bridge_tournament.presentation.telegram.handler;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.send.SendDocument;
import org.telegram.telegrambots.meta.api.objects.InputFile;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.movement.MovementTemplateDto;
import thor.bridge_tournament.core.port.dto.movement.MovementTemplateSummaryDto;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.presentation.html.HtmlMovementCreator;
import thor.bridge_tournament.presentation.telegram.MovementTemplateFile;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.UserSession;
import thor.bridge_tournament.presentation.telegram.session.state.tournament.SelectionButtons;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class ListMyMovementsHandler implements CommandHandler {
    private final MovementService movements;
    private final HtmlMovementCreator html;

    @Override
    public TelegramCommand getCommand() {
        return TelegramCommand.LIST_MY_MOVEMENTS;
    }

    @Override
    public String getDescription() {
        return "Посмотреть свои движения";
    }

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) throws TelegramApiException {
        List<MovementTemplateSummaryDto> templates = movements.getPersonalTemplates(userId);
        long chatId = TelegramUtils.getChatId(update);
        if (templates.isEmpty()) {
            TournamentMessages.send(client, chatId, "У вас пока нет сохранённых шаблонов движения.");
            return Optional.empty();
        }
        SelectionButtons<MovementTemplateSummaryDto> buttons = new SelectionButtons<>(
                MovementTemplateSummaryDto::id, ListMyMovementsHandler::label, "movement");
        buttons.sendInfo(client, chatId, "Выберите свой шаблон движения.", templates, true);
        long telegramId = TelegramUtils.getUser(update).getId();
        return Optional.of((reply, activeClient) -> {
            if (TelegramUtils.getChatId(reply) != chatId || TelegramUtils.getUser(reply).getId() != telegramId
                    || !buttons.handles(reply)) return false;
            try {
                SelectionButtons.Selection<MovementTemplateSummaryDto> selection = buttons.handle(reply, activeClient, templates);
                if (selection.cancelled()) return true;
                if (selection.value() == null) {
                    buttons.sendInfo(activeClient, chatId, "Выберите свой шаблон движения.", templates, true);
                    return false;
                }
                sendTemplate(activeClient, chatId, movements.getPersonalTemplate(userId, selection.value().id()));
                return true;
            } catch (TelegramApiException error) {
                throw new RuntimeException(error);
            }
        });
    }

    private static String label(MovementTemplateSummaryDto template) {
        String name = template.description() == null ? template.type() : template.description() + " · " + template.type();
        return name + " · " + template.pairsCount() + " пар · " + template.roundsCount() + " тур.";
    }

    private void sendTemplate(TelegramClient client, long chatId, MovementTemplateDto template) throws TelegramApiException {
        byte[] report = html.createTemplate(template).getBytes(StandardCharsets.UTF_8);
        byte[] json = MovementTemplateFile.write(template);
        sendDocument(client, chatId, "movement.html", report);
        sendDocument(client, chatId, "movement.json", json);
    }

    private static void sendDocument(TelegramClient client, long chatId, String name, byte[] contents) throws TelegramApiException {
        client.execute(SendDocument.builder().chatId(chatId)
                .document(new InputFile(new ByteArrayInputStream(contents), name)).build());
    }
}
