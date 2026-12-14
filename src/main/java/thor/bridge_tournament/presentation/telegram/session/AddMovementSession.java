package thor.bridge_tournament.presentation.telegram.session;

import lombok.RequiredArgsConstructor;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Document;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.movement.MovementValidator;
import thor.bridge_tournament.core.port.dto.movement.MovementDto;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.presentation.telegram.MovementTemplateFile;
import thor.bridge_tournament.presentation.telegram.TelegramFileUtils;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;

import java.util.UUID;

@RequiredArgsConstructor
public class AddMovementSession implements UserSession {
    private final MovementService movementService;
    private final TelegramFileUtils fileUtils;
    private final UUID authorId;
    private final String authorLabel;
    private final String token = UUID.randomUUID().toString().substring(0, 8) + ":movetemplate:";
    private MovementDto pending;
    private String pendingDescription;

    public static UserSession open(MovementService movements, TelegramFileUtils files, UUID authorId, String authorLabel,
                                   Update update, TelegramClient client) {
        try {
            TournamentMessages.send(client, TelegramUtils.getChatId(update), "Отправьте JSON-файл с шаблоном движения.");
        } catch (TelegramApiException error) {
            throw new RuntimeException(error);
        }
        return new AddMovementSession(movements, files, authorId, authorLabel);
    }

    @Override
    public boolean handleMessage(Update update, TelegramClient client) {
        try {
            if (pending != null) {
                if (!update.hasCallbackQuery()) return false;
                client.execute(AnswerCallbackQuery.builder().callbackQueryId(update.getCallbackQuery().getId()).build());
                String data = update.getCallbackQuery().getData();
                if ((token + "cancel").equals(data)) return true;
                if (!(token + "save").equals(data)) return false;
                save(client, TelegramUtils.getChatId(update), pendingDescription, pending);
                return true;
            }
            if (!update.hasMessage() || !update.getMessage().hasDocument()) {
                TournamentMessages.send(client, TelegramUtils.getChatId(update), "Прикрепите JSON-файл с движением. Отмена через /cancel.");
                return false;
            }
            MovementTemplateFile request = MovementTemplateFile.read(readFile(update, client));
            MovementDto template = request.movement();
            long chatId = TelegramUtils.getChatId(update);
            if (new MovementValidator().repeatsOpponents(template.body())) {
                pending = template;
                pendingDescription = request.description();
                InlineKeyboardRow buttons = new InlineKeyboardRow(
                        InlineKeyboardButton.builder().text("Добавить шаблон").callbackData(token + "save").build(),
                        InlineKeyboardButton.builder().text("Отмена").callbackData(token + "cancel").build());
                client.execute(SendMessage.builder().chatId(chatId)
                        .text("В шаблоне некоторые пары встречаются повторно. Добавить его?")
                        .replyMarkup(InlineKeyboardMarkup.builder().keyboardRow(buttons).build()).build());
                return false;
            }
            save(client, chatId, request.description(), template);
            return true;
        } catch (TelegramApiException error) {
            throw new RuntimeException(error);
        }
    }

    private void save(TelegramClient client, long chatId, String description, MovementDto template) throws TelegramApiException {
        movementService.addMovementTemplate(authorId, authorLabel, description, template);
        TournamentMessages.send(client, chatId, "Шаблон движения добавлен.");
    }

    private String readFile(Update update, TelegramClient client) {
        Document document = update.getMessage().getDocument();
        return fileUtils.downloadFileAndRead(document.getFileId(), client);
    }
}
