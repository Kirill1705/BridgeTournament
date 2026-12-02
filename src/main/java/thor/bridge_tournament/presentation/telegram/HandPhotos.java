package thor.bridge_tournament.presentation.telegram;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.GetFile;
import org.telegram.telegrambots.meta.api.objects.File;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.photo.PhotoSize;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.card.Card;
import thor.bridge_tournament.core.domain.card.CardNominal;
import thor.bridge_tournament.core.domain.card.Hand;
import thor.bridge_tournament.core.port.output.HandPhotoArchive;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Component
@Slf4j
public class HandPhotos {
    private static final int MAX_IMAGE_BYTES = 4 * 1024 * 1024;
    private static final int MAX_RESPONSE_BYTES = 64 * 1024;
    private static final String REQUEST_ID_HEADER = "X-Request-ID";
    private static final String RESULT_HEADER = "X-Recognition-Result";
    private static final String CARD_COUNT_HEADER = "X-Recognized-Card-Count";
    private static final String DIAGNOSTICS_HEADER = "X-Recognition-Diagnostics";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration RECOGNITION_TIMEOUT = Duration.ofSeconds(12);
    private final URI endpoint;
    private final HttpClient recognizer;
    private final String workerAddress;
    private final HandPhotoArchive archive;
    @Getter private final double attentionThreshold;
    private final ObjectMapper mapper = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    public HandPhotos(@Value("${bridge.hand-recognition.url:}") String url,
                      @Value("${bridge.hand-recognition.attention-threshold:0.85}") double attentionThreshold, HandPhotoArchive archive) {
        if (!Double.isFinite(attentionThreshold) || attentionThreshold < 0 || attentionThreshold > 1) {
            throw new IllegalArgumentException("Hand recognition attention threshold must be between 0 and 1");
        }
        this.attentionThreshold = attentionThreshold;
        this.archive = archive;
        endpoint = url.isBlank() ? null : URI.create(url.strip());
        recognizer = endpoint == null ? null : HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
        workerAddress = endpoint == null ? "disabled" : endpoint.getScheme() + "://" + endpoint.getHost()
                + (endpoint.getPort() < 0 ? "" : ":" + endpoint.getPort());
        log.info("Hand photo recognition configured: worker={}, attention_threshold={}, max_image_bytes={}, connect_timeout_ms={}, request_timeout_ms={}",
                workerAddress, attentionThreshold, MAX_IMAGE_BYTES, CONNECT_TIMEOUT.toMillis(), RECOGNITION_TIMEOUT.toMillis());
    }

    public static Optional<String> fileId(Update update) {
        if (!update.hasMessage() || !update.getMessage().hasPhoto()) return Optional.empty();
        return update.getMessage().getPhoto().stream()
                .max(Comparator.comparingLong(photo -> (long) photo.getWidth() * photo.getHeight()))
                .map(PhotoSize::getFileId);
    }

    public RecognitionResult recognize(String requestId, String fileId, TelegramClient client) {
        long started = System.nanoTime();
        if (endpoint == null) {
            log.warn("Hand photo request_id={} outcome=unavailable reason=worker_url_missing", requestId);
            throw new UnavailableException();
        }
        String phase = "telegram_get_file";
        try {
            log.info("Hand photo request_id={} phase={} event=start", requestId, phase);
            File file = client.execute(GetFile.builder().fileId(fileId).build());
            log.info("Hand photo request_id={} phase={} event=done declared_bytes={} elapsed_ms={}",
                    requestId, phase, file.getFileSize(), elapsed(started));
            if (file.getFileSize() != null && file.getFileSize() > MAX_IMAGE_BYTES) {
                log.warn("Hand photo request_id={} outcome=rejected reason=telegram_file_too_large declared_bytes={}",
                        requestId, file.getFileSize());
                return new RejectedRecognition(OptionalInt.empty());
            }
            phase = "telegram_download";
            long downloadStarted = System.nanoTime();
            log.info("Hand photo request_id={} phase={} event=start", requestId, phase);
            byte[] image;
            try (InputStream source = client.downloadFileAsStream(file)) {
                image = source.readNBytes(MAX_IMAGE_BYTES + 1);
            }
            log.info("Hand photo request_id={} phase={} event=done bytes={} elapsed_ms={}",
                    requestId, phase, image.length, elapsed(downloadStarted));
            if (image.length == 0 || image.length > MAX_IMAGE_BYTES) {
                log.warn("Hand photo request_id={} outcome=rejected reason={} bytes={}",
                        requestId, image.length == 0 ? "empty_download" : "download_too_large", image.length);
                return new RejectedRecognition(OptionalInt.empty());
            }
            phase = "worker_http";
            HttpRequest request = HttpRequest.newBuilder(endpoint).timeout(RECOGNITION_TIMEOUT)
                    .header("Content-Type", "application/octet-stream")
                    .header("Accept", "application/json")
                    .header(DIAGNOSTICS_HEADER, "1")
                    .header(REQUEST_ID_HEADER, requestId)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(image)).build();
            long httpStarted = System.nanoTime();
            log.info("Hand photo request_id={} phase={} event=start worker={} bytes={}",
                    requestId, phase, workerAddress, image.length);
            HttpResponse<byte[]> response = recognizer.send(request, HttpResponse.BodyHandlers.ofByteArray());
            String reason = response.headers().firstValue(RESULT_HEADER)
                    .filter(value -> value.matches("[a-z_]{1,48}")).orElse("unspecified");
            log.info("Hand photo request_id={} phase={} event=done status={} worker_result={} response_bytes={} elapsed_ms={}",
                    requestId, phase, response.statusCode(), reason, response.body().length, elapsed(httpStarted));
            if (response.statusCode() == 422 || response.statusCode() == 413) {
                OptionalInt cardCount = response.headers().firstValue(CARD_COUNT_HEADER)
                        .filter(value -> value.matches("[0-9]|1[0-2]"))
                        .map(value -> OptionalInt.of(Integer.parseInt(value))).orElseGet(OptionalInt::empty);
                log.info("Hand photo request_id={} outcome=rejected reason={} recognized_cards={} total_ms={}",
                        requestId, reason, cardCount.orElse(-1), elapsed(started));
                if (response.statusCode() == 422 && reason.equals("fewer_than_thirteen") && cardCount.isPresent()) {
                    archiveIncomplete(requestId, image, response.body(), cardCount.getAsInt());
                }
                return new RejectedRecognition(cardCount);
            }
            if (response.statusCode() != 200 || response.body().length > MAX_RESPONSE_BYTES) {
                log.warn("Hand photo request_id={} outcome=unavailable reason=unexpected_worker_response status={}",
                        requestId, response.statusCode());
                throw new UnavailableException();
            }
            phase = "worker_response_validation";
            JsonNode prediction = mapper.readTree(response.body());
            Recognition result = parseRecognition(mapper.treeToValue(prediction, WorkerResponse.class));
            capture(requestId, image, prediction, result.hand().cards().size(), false);
            log.info("Hand photo request_id={} outcome=recognized cards={} total_ms={}",
                    requestId, result.hand().cards().size(), elapsed(started));
            return result;
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            log.warn("Hand photo request_id={} phase={} outcome=unavailable reason=interrupted total_ms={}",
                    requestId, phase, elapsed(started));
        } catch (UnavailableException error) {
            throw error;
        } catch (IOException | TelegramApiException | RuntimeException error) {
            log.warn("Hand photo request_id={} phase={} outcome=unavailable worker={} errors={} total_ms={}",
                    requestId, phase, workerAddress, errorTypes(error), elapsed(started));
        }
        throw new UnavailableException();
    }

    public void acceptCapture(String requestId, String hand) {
        Hand confirmed = Hand.fromPbn(hand);
        archive.accept(UUID.fromString(requestId), confirmed.toPbn(),
                confirmed.cards().stream().map(this::workerCardName).sorted().toList());
    }

    public void discardCapture(String requestId) {
        archive.discard(UUID.fromString(requestId));
    }

    private void archiveIncomplete(String requestId, byte[] image, byte[] body, int recognizedCount) {
        if (body.length == 0 || body.length > MAX_RESPONSE_BYTES) return;
        try {
            capture(requestId, image, mapper.readTree(body), recognizedCount, true);
        } catch (IOException error) {
            log.warn("Hand photo archive request_id={} outcome=invalid_worker_diagnostics", requestId);
        }
    }

    private void capture(String requestId, byte[] image, JsonNode prediction, int recognizedCount, boolean incomplete) {
        if (prediction == null) return;
        JsonNode diagnostics = prediction.path("diagnostics");
        JsonNode selected = diagnostics.path("selected");
        if (!selected.isArray() || selected.size() != recognizedCount || !diagnostics.path("detections").isArray()
                || !diagnostics.path("model_sha256").asText().matches("[0-9a-f]{64}")) return;
        Set<String> cards = new HashSet<>();
        for (JsonNode card : selected) {
            if (!card.isTextual() || !card.textValue().matches("[2-9TJQKA][SHDC]") || !cards.add(card.textValue())) return;
        }
        if (!incomplete && cards.stream().anyMatch(card -> !prediction.path("confidence").has(card))) return;
        archive.capture(UUID.fromString(requestId), image, prediction.toString(), incomplete);
    }

    private Recognition parseRecognition(WorkerResponse response) {
        Hand hand = Hand.fromPbn(response.hand());
        if (response.confidence() == null || response.confidence().size() != hand.cards().size()) {
            throw new IllegalArgumentException("Expected one confidence score for every card");
        }
        var confidence = new HashMap<Card, Double>();
        for (Card card : hand.cards()) {
            Double score = response.confidence().get(workerCardName(card));
            if (score == null || !Double.isFinite(score) || score < 0 || score > 1) {
                throw new IllegalArgumentException("Invalid recognition confidence");
            }
            confidence.put(card, score);
        }
        return new Recognition(hand, Map.copyOf(confidence));
    }

    private String workerCardName(Card card) {
        String rank = card.nominal() == CardNominal.TEN ? "T" : card.nominal().toStandardName();
        return rank + card.suit().toStandardName().toUpperCase(Locale.ROOT);
    }

    private record WorkerResponse(String hand, Map<String, Double> confidence, JsonNode diagnostics) {
    }

    public sealed interface RecognitionResult permits Recognition, RejectedRecognition {
    }

    public record Recognition(Hand hand, Map<Card, Double> confidence) implements RecognitionResult {
    }

    public record RejectedRecognition(OptionalInt recognizedCardCount) implements RecognitionResult {
    }

    private static long elapsed(long started) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    }

    private static String errorTypes(Throwable error) {
        StringBuilder names = new StringBuilder();
        for (int depth = 0; error != null && depth < 6; depth++, error = error.getCause()) {
            if (!names.isEmpty()) names.append('/');
            names.append(error.getClass().getSimpleName());
        }
        return names.toString();
    }

    public static class UnavailableException extends RuntimeException {
    }
}
