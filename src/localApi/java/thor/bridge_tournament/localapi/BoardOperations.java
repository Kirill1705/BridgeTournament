package thor.bridge_tournament.localapi;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.port.dto.tournament_result.BoardViewDto;
import thor.bridge_tournament.core.port.dto.tournament_result.BoardViewDto.UnplayedBoard;
import thor.bridge_tournament.core.port.input.BoardDealService;
import thor.bridge_tournament.core.port.input.BoardDealService.DealClear;
import thor.bridge_tournament.core.port.input.BoardProtocolService;
import thor.bridge_tournament.core.service.access.OperationLogContext;
import thor.bridge_tournament.localapi.ApiModels.Hand;
import thor.bridge_tournament.localapi.ApiModels.Protocol;
import thor.bridge_tournament.presentation.telegram.HandPhotos;

import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;

@Component
public class BoardOperations {
    private static final Logger LOG = LoggerFactory.getLogger(BoardOperations.class);
    private final BoardProtocolService protocols;
    private final BoardDealService hands;
    private final HandPhotos photos;

    public BoardOperations(BoardProtocolService protocols, BoardDealService hands, HandPhotos photos) {
        this.protocols = protocols;
        this.hands = hands;
        this.photos = photos;
    }

    public Protocol protocol(UUID actor, int board, boolean byId, Acknowledgement confirmation) {
        UnplayedBoard acknowledged = confirmation == null ? null : confirmation.toPort();
        BoardViewDto view = protocols.viewAsCurrentRole(actor, board, byId, acknowledged);
        if (view.warning() != null) {
            ApiErrors.requireConfirmation("unplayed-board", "Вы ещё не играли эту сдачу. Подтвердите просмотр расклада.",
                    view.warning(), acknowledged);
        }
        return Protocol.from(view.protocol());
    }

    public void clear(UUID actor, int board, boolean byId, DealClear confirmation) {
        DealClear target = hands.prepareDealClear(actor, board, byId);
        if (confirmation != null || target.linkedTournamentIds().size() > 1) {
            ApiErrors.requireConfirmation("deal-clear-required",
                    "Подтвердите очистку расклада и минимакса во всех связанных турнирах.", target, confirmation);
        }
        hands.clearDeal(actor, target);
    }

    public Hand recognize(UUID actor, InputStream input) throws IOException {
        byte[] image = input.readNBytes(HandPhotos.MAX_IMAGE_BYTES + 1);
        if (image.length == 0) throw new DomainValidationException("Фото не передано.");
        if (image.length > HandPhotos.MAX_IMAGE_BYTES) {
            throw new ResponseStatusException(HttpStatus.valueOf(413), "Фото должно быть не больше 4 МБ.");
        }
        UUID requestId = UUID.randomUUID();
        LOG.info("rest_hand_recognition_started operation_id={} request_id={} actor_id={} bytes={}",
                MDC.get(OperationLogContext.ID), requestId, actor, image.length);
        try {
            HandPhotos.RecognitionResult result = photos.recognizeUpload(requestId, image);
            if (result instanceof HandPhotos.Recognition recognized) {
                LOG.info("rest_hand_recognition_completed request_id={} actor_id={}", requestId, actor);
                return new Hand(recognized.hand().toPbn());
            }
            LOG.info("rest_hand_recognition_rejected request_id={} actor_id={}", requestId, actor);
            throw new DomainValidationException("На фото не распознана полная рука из 13 карт.");
        } catch (HandPhotos.UnavailableException unavailable) {
            LOG.warn("rest_hand_recognition_unavailable request_id={} actor_id={}", requestId, actor);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Распознавание фото недоступно.");
        }
    }

    public record Acknowledgement(@NotNull UUID tournamentId, @NotNull @Positive Integer boardId,
                                  @NotNull @Positive Integer boardNumber) {
        public UnplayedBoard toPort() {
            return new UnplayedBoard(tournamentId, boardId, boardNumber);
        }
    }
}
