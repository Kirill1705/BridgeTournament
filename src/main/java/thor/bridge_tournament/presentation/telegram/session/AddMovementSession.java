package thor.bridge_tournament.presentation.telegram.session;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.Data;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Document;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.movement.MovementBodyNode;
import thor.bridge_tournament.core.domain.movement.MovementValidator;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.port.dto.movement.MovementDto;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.presentation.telegram.TelegramFileUtils;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;

import java.util.ArrayList;
import java.util.List;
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
            String jsonString = readFile(update, client);
            ObjectMapper mapper = new ObjectMapper();
            MovementAddRequest request = mapper.readValue(jsonString, MovementAddRequest.class);
            if (request == null || request.type == null || request.rounds == null || request.pairs == null
                    || request.pairs < 2 || request.body == null) {
                throw new DomainValidationException("В шаблоне укажите type, rounds, pairs и body.");
            }
            MovementDto template = new MovementDto(request.type, request.rounds, request.pairs,
                    parseBody(request.body, request.pairs / 2));
            long chatId = TelegramUtils.getChatId(update);
            if (new MovementValidator().repeatsOpponents(template.body())) {
                pending = template;
                pendingDescription = request.description;
                InlineKeyboardRow buttons = new InlineKeyboardRow(
                        InlineKeyboardButton.builder().text("Добавить шаблон").callbackData(token + "save").build(),
                        InlineKeyboardButton.builder().text("Отмена").callbackData(token + "cancel").build());
                client.execute(SendMessage.builder().chatId(chatId)
                        .text("В шаблоне некоторые пары встречаются повторно. Добавить его?")
                        .replyMarkup(InlineKeyboardMarkup.builder().keyboardRow(buttons).build()).build());
                return false;
            }
            save(client, chatId, request.description, template);
            return true;
        } catch (JsonProcessingException error) {
            throw new DomainValidationException("JSON-файл не удалось прочитать. Проверьте формат шаблона.");
        } catch (TelegramApiException error) {
            throw new RuntimeException(error);
        }
    }

    private void save(TelegramClient client, long chatId, String description, MovementDto template) throws TelegramApiException {
        movementService.addMovementTemplate(authorId, authorLabel, description, template);
        TournamentMessages.send(client, chatId, "Шаблон движения добавлен.");
    }

    private List<MovementBodyNode> parseBody(int[][] data, int tablesCount) {
        List<MovementBodyNode> nodes = new ArrayList<>();
        for (int i = 0; i < data.length; i++) {
            int[] meeting = data[i];
            if (meeting == null || meeting.length != 3) {
                throw new DomainValidationException("Каждая встреча в body должна содержать номера пар NS и EW и номер набора сдач.");
            }
            nodes.add(new MovementBodyNode(meeting[0], meeting[1], meeting[2], i / tablesCount + 1, i % tablesCount));
        }
        return nodes;
    }

    private String readFile(Update update, TelegramClient client) {
        Document document = update.getMessage().getDocument();
        return fileUtils.downloadFileAndRead(document.getFileId(), client);
    }

    @Data
    public static class MovementAddRequest {
        private String type;

        private String description;

        private Integer rounds;

        private Integer pairs;

        private int[][] body;
    }
}
