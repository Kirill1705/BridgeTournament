package thor.bridge_tournament.infrastructure.mapping;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import thor.bridge_tournament.core.domain.movement.MovementBodyRows;
import thor.bridge_tournament.core.port.dto.movement.MovementDto;
import thor.bridge_tournament.infrastructure.jpa.MovementEntity;

public class MovementMapper {
    private static final ObjectMapper JSON = new ObjectMapper();

    public static MovementDto toDto(MovementEntity entity) {
        return new MovementDto(
                entity.getType(),
                entity.getRoundsCount(),
                entity.getPairsCount(),
                MovementBodyRows.decode(readBody(entity.getBody()), entity.getPairsCount())
        );
    }

    public static MovementEntity toEntity(MovementDto dto) {
        MovementEntity entity = new MovementEntity();
        entity.setType(dto.type());
        entity.setRoundsCount(dto.roundsCount());
        entity.setPairsCount(dto.pairsCount());
        entity.setBody(writeBody(MovementBodyRows.encode(dto.body(), dto.pairsCount())));
        return entity;
    }

    private static String writeBody(int[][] body) {
        try {
            return JSON.writeValueAsString(body);
        } catch (JsonProcessingException e) {
            throw new RuntimeException(e);
        }
    }

    private static int[][] readBody(String body) {
        try {
            return JSON.readValue(body, int[][].class);
        } catch (JsonProcessingException e) {
            throw new RuntimeException(e);
        }
    }
}
