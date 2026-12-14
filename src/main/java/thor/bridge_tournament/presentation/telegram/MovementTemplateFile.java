package thor.bridge_tournament.presentation.telegram;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import thor.bridge_tournament.core.domain.movement.MovementBodyRows;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.port.dto.movement.MovementDto;
import thor.bridge_tournament.core.port.dto.movement.MovementTemplateDto;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record MovementTemplateFile(String type, Integer rounds, Integer pairs, int[][] body, String description) {
    private static final ObjectMapper JSON = new ObjectMapper();

    public static MovementTemplateFile read(String file) {
        try {
            MovementTemplateFile template = JSON.readValue(file, MovementTemplateFile.class);
            if (template == null || template.type == null || template.rounds == null || template.pairs == null
                    || template.pairs < 2 || template.body == null) {
                throw new DomainValidationException("В шаблоне укажите type, rounds, pairs и body.");
            }
            return template;
        } catch (JsonProcessingException error) {
            throw new DomainValidationException("JSON-файл не удалось прочитать. Проверьте формат шаблона.");
        }
    }

    public MovementDto movement() {
        return new MovementDto(type, rounds, pairs, MovementBodyRows.decode(body, pairs));
    }

    public static byte[] write(MovementTemplateDto template) {
        MovementDto movement = template.movement();
        MovementTemplateFile file = new MovementTemplateFile(movement.type(), movement.roundsCount(), movement.pairsCount(),
                MovementBodyRows.encode(movement.body(), movement.pairsCount()), template.description());
        try {
            return JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(file);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("Не удалось сформировать JSON шаблона движения.", error);
        }
    }
}
