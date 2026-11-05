package thor.bridge_tournament.presentation.telegram;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.Document;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.exception.DomainValidationException;

import java.util.Locale;

@Component
@RequiredArgsConstructor
public class PbnFiles {
    private final TelegramFileUtils files;

    public String read(Update update, TelegramClient client) {
        Document document = update.hasMessage() ? update.getMessage().getDocument() : null;
        if (document == null || document.getFileName() == null || !document.getFileName().toLowerCase(Locale.ROOT).endsWith(".pbn")) {
            throw new DomainValidationException("Пришлите файл с расширением .pbn как документ");
        }
        if (document.getFileSize() != null && document.getFileSize() > 2_000_000) {
            throw new DomainValidationException("PBN-файл должен быть не больше 2 МБ");
        }
        return files.downloadFileAndRead(document.getFileId(), client);
    }
}
