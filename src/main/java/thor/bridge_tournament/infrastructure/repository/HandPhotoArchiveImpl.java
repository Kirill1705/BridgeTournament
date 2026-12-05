package thor.bridge_tournament.infrastructure.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.TransactionException;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.HandPhotoArchive;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

@Slf4j
@Repository
public class HandPhotoArchiveImpl implements HandPhotoArchive {
    private static final Duration PARTIAL_FILE_LIFETIME = Duration.ofDays(1);
    private static final Duration RETENTION = Duration.ofDays(30);
    private final JdbcTemplate jdbc;
    private final TransactionalManager transactions;
    private final Path directory;
    private final ObjectMapper json = new ObjectMapper();

    public HandPhotoArchiveImpl(JdbcTemplate jdbc, TransactionalManager transactions,
            @Value("${bridge.hand-recognition.archive-directory}") String directory) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.directory = Path.of(directory).toAbsolutePath().normalize();
        if (directory.isBlank() || this.directory.equals(this.directory.getRoot())) {
            throw new IllegalArgumentException("Hand photo archive requires a dedicated directory");
        }
    }

    @Override
    public void capture(UUID requestId, InputStream photo) {
        Instant capturedAt = Instant.now();
        try {
            int inserted = jdbc.update("""
                    INSERT INTO hand_photo_diagnostics (request_id, captured_at, expires_at, status, photo_path, prediction)
                    VALUES (?, ?, ?, 'PENDING', ?, '{}'::jsonb)
                    ON CONFLICT (request_id) DO NOTHING
                    """, requestId, Timestamp.from(capturedAt), Timestamp.from(capturedAt.plus(RETENTION)),
                    photoPath(requestId).getFileName().toString());
            if (inserted == 0) return;
            try {
                writePhoto(requestId, photo);
            } catch (IOException | SecurityException e) {
                jdbc.update("DELETE FROM hand_photo_diagnostics WHERE request_id = ?", requestId);
                logFailure(requestId, "write_photo", e);
            }
        } catch (DataAccessException e) {
            logFailure(requestId, "capture", e);
        }
    }

    @Override
    public void recordRecognition(UUID requestId, Outcome outcome, String prediction) {
        Status status = switch (outcome) {
            case RECOGNIZED -> Status.PENDING;
            case INCOMPLETE -> Status.INCOMPLETE;
            case FAILED -> Status.FAILED;
        };
        try {
            jdbc.update("""
                    UPDATE hand_photo_diagnostics SET status = ?, prediction = CAST(? AS jsonb)
                    WHERE request_id = ? AND status = 'PENDING' AND prediction = '{}'::jsonb
                    """, status.name(), prediction, requestId);
        } catch (DataAccessException e) {
            logFailure(requestId, "record_recognition", e);
        }
    }

    @Override
    public void accept(UUID requestId, String confirmedHand, List<String> confirmedCards) {
        change(requestId, "accept", capture -> {
            if (capture.confirmed() || capture.status() == Status.DISCARDED || !capture.expiresAt().isAfter(Instant.now())) return;
            List<String> selected = selectedCards(capture.prediction());
            List<String> removed = selected.stream().filter(card -> !confirmedCards.contains(card)).sorted().toList();
            List<String> added = confirmedCards.stream().filter(card -> !selected.contains(card)).sorted().toList();
            Status status = capture.status();
            if (status == Status.PENDING) {
                status = removed.isEmpty() && added.isEmpty() ? Status.CONFIRMED : Status.CORRECTED;
            }
            jdbc.update("""
                    UPDATE hand_photo_diagnostics SET status = ?, confirmed_hand = ?, corrections = CAST(? AS jsonb)
                    WHERE request_id = ?
                    """, status.name(), confirmedHand,
                    json.valueToTree(Map.of("removed", removed, "added", added)).toString(), requestId);
        });
    }

    @Override
    public void discard(UUID requestId) {
        try {
            jdbc.update("""
                    UPDATE hand_photo_diagnostics SET status = 'DISCARDED' WHERE request_id = ? AND status = 'PENDING'
                    """, requestId);
        } catch (DataAccessException e) {
            logFailure(requestId, "discard", e);
        }
    }

    @Scheduled(initialDelay = 60_000, fixedDelay = 900_000)
    public void purgeExpired() {
        Instant now = Instant.now();
        List<UUID> expired;
        try {
            expired = jdbc.queryForList("""
                    SELECT request_id FROM hand_photo_diagnostics WHERE expires_at <= ?
                    ORDER BY expires_at LIMIT 500
                    """, UUID.class, Timestamp.from(now));
        } catch (DataAccessException e) {
            logFailure(null, "list_expired", e);
            return;
        }
        for (UUID requestId : expired) {
            change(requestId, "expire", capture -> {
                if (!capture.expiresAt().isAfter(now)) delete(requestId);
            });
        }
        if (!Files.isDirectory(directory)) return;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, "*.part")) {
            for (Path file : files) {
                if (Files.getLastModifiedTime(file).toInstant().isBefore(now.minus(PARTIAL_FILE_LIFETIME))) {
                    Files.deleteIfExists(file);
                }
            }
        } catch (IOException e) {
            logFailure(null, "purge_partial_files", e);
        }
    }

    private void change(UUID requestId, String action, Consumer<Capture> operation) {
        try {
            transactions.executeTransactional(() -> {
                Optional<Capture> capture = jdbc.query("""
                        SELECT status, expires_at, confirmed_hand IS NOT NULL AS confirmed, prediction
                        FROM hand_photo_diagnostics WHERE request_id = ? FOR UPDATE
                        """, (row, index) -> new Capture(Status.valueOf(row.getString("status")),
                                row.getTimestamp("expires_at").toInstant(), row.getBoolean("confirmed"),
                                row.getString("prediction")), requestId).stream().findFirst();
                capture.ifPresent(operation);
            });
        } catch (DataAccessException | TransactionException | UncheckedIOException | SecurityException e) {
            logFailure(requestId, action, e);
        }
    }

    private List<String> selectedCards(String predictionJson) {
        List<String> cards = new ArrayList<>();
        try {
            JsonNode prediction = json.readTree(predictionJson);
            JsonNode selected = prediction.path("diagnostics").path("selected");
            if (selected.isArray()) {
                for (JsonNode code : selected) cards.add(code.textValue());
            } else {
                prediction.path("confidence").fieldNames().forEachRemaining(cards::add);
            }
        } catch (JsonProcessingException e) {
            throw new UncheckedIOException(e);
        }
        return cards;
    }

    private Path photoPath(UUID requestId) {
        return directory.resolve(requestId + ".jpg");
    }

    private void writePhoto(UUID requestId, InputStream photo) throws IOException {
        Files.createDirectories(directory);
        boolean posix = Files.getFileStore(directory).supportsFileAttributeView("posix");
        if (posix) Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwx------"));
        Path pending = posix
                ? Files.createTempFile(directory, requestId + "-", ".part",
                        PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-r--r--")))
                : Files.createTempFile(directory, requestId + "-", ".part");
        try {
            try (OutputStream destination = Files.newOutputStream(pending)) {
                photo.transferTo(destination);
            }
            try {
                Files.move(pending, photoPath(requestId), StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(pending, photoPath(requestId));
            }
        } finally {
            Files.deleteIfExists(pending);
        }
    }

    private void delete(UUID requestId) {
        try {
            Files.deleteIfExists(photoPath(requestId));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        jdbc.update("DELETE FROM hand_photo_diagnostics WHERE request_id = ?", requestId);
    }

    private void logFailure(UUID requestId, String action, Exception error) {
        log.warn("Hand photo archive request_id={} action={} outcome=failed error={}",
                requestId, action, error.getClass().getSimpleName());
    }

    private record Capture(Status status, Instant expiresAt, boolean confirmed, String prediction) {
    }

    private enum Status { PENDING, INCOMPLETE, CONFIRMED, CORRECTED, FAILED, DISCARDED }
}
