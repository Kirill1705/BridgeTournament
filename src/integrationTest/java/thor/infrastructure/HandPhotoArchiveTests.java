package thor.infrastructure;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.infrastructure.repository.HandPhotoArchiveImpl;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@InfrastructureTest
public class HandPhotoArchiveTests {
    private static final byte[] PHOTO = {7, 8, 9};
    private static final String FULL_PREDICTION = """
            {"hand":"T64..J9854.KQJ62","diagnostics":{"selected":["TS","6S","4S","JD","9D","8D","5D","4D","KC","QC","JC","6C","2C"],
            "detections":[{"card":"2C","score":0.9,"box":[1,2,3,4]}]}}
            """;
    private static final String CONFIRMED_HAND = "AT64..J9854.KQJ6";
    private static final List<String> CONFIRMED = List.of("AS", "TS", "6S", "4S", "JD", "9D", "8D", "5D", "4D", "KC", "QC", "JC", "6C");
    @TempDir private Path directory;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionalManager transactions;
    private HandPhotoArchiveImpl archive;

    @BeforeEach
    public void setup() {
        archive = new HandPhotoArchiveImpl(jdbc, transactions, directory.toString());
    }

    @Test
    public void correctedPhotoKeepsOriginalBytesAndDetectionsWithTheNetEditsForThirtyDays() throws IOException {
        UUID requestId = UUID.randomUUID();
        archive.capture(requestId, PHOTO, FULL_PREDICTION, false);
        assertEquals("PENDING", status(requestId));
        archive.accept(requestId, CONFIRMED_HAND, CONFIRMED);
        archive.discard(requestId);
        assertEquals("CORRECTED", status(requestId));
        assertArrayEquals(PHOTO, Files.readAllBytes(photo(requestId)));
        assertEquals(CONFIRMED_HAND, jdbc.queryForObject("""
                SELECT confirmed_hand FROM hand_photo_diagnostics WHERE request_id = ?
                """, String.class, requestId));
        assertEquals("[\"2C\"]", jdbc.queryForObject("""
                SELECT corrections->'removed' FROM hand_photo_diagnostics WHERE request_id = ?
                """, String.class, requestId));
        assertEquals("[\"AS\"]", jdbc.queryForObject("""
                SELECT corrections->'added' FROM hand_photo_diagnostics WHERE request_id = ?
                """, String.class, requestId));
        assertEquals("0.9", jdbc.queryForObject("""
                SELECT prediction #>> '{diagnostics,detections,0,score}' FROM hand_photo_diagnostics WHERE request_id = ?
                """, String.class, requestId));
        assertEquals(2_592_000, jdbc.queryForObject("""
                SELECT extract(epoch FROM expires_at - captured_at)::int FROM hand_photo_diagnostics WHERE request_id = ?
                """, Integer.class, requestId));
    }

    @Test
    public void incompletePhotoSurvivesCancellationAndCanBeLinkedToAConfirmedTextHand() throws IOException {
        UUID requestId = UUID.randomUUID();
        archive.capture(requestId, PHOTO, """
                {"diagnostics":{"selected":["AS"],"detections":[{"card":"AS","score":0.8,"box":[1,2,3,4]}]}}
                """, true);
        archive.discard(requestId);
        archive.accept(requestId, CONFIRMED_HAND, CONFIRMED);
        assertEquals("INCOMPLETE", status(requestId));
        assertEquals(12, jdbc.queryForObject("""
                SELECT jsonb_array_length(corrections->'added') FROM hand_photo_diagnostics WHERE request_id = ?
                """, Integer.class, requestId));
        assertArrayEquals(PHOTO, Files.readAllBytes(photo(requestId)));
    }

    @Test
    public void unchangedCancelledAndExpiredPhotosAreDeletedTogetherWithTheirRows() {
        UUID unchanged = UUID.randomUUID();
        archive.capture(unchanged, PHOTO, FULL_PREDICTION, false);
        List<String> original = List.of("TS", "6S", "4S", "JD", "9D", "8D", "5D", "4D", "KC", "QC", "JC", "6C", "2C");
        archive.accept(unchanged, "T64..J9854.KQJ62", original);
        UUID cancelled = UUID.randomUUID();
        archive.capture(cancelled, PHOTO, FULL_PREDICTION, false);
        archive.discard(cancelled);
        UUID expired = UUID.randomUUID();
        archive.capture(expired, PHOTO, FULL_PREDICTION, true);
        jdbc.update("UPDATE hand_photo_diagnostics SET expires_at = now() - interval '1 second' WHERE request_id = ?", expired);
        archive.purgeExpired();

        for (UUID requestId : List.of(unchanged, cancelled, expired)) {
            assertFalse(Files.exists(photo(requestId)));
            assertEquals(0, jdbc.queryForObject("""
                    SELECT count(*) FROM hand_photo_diagnostics WHERE request_id = ?
                    """, Integer.class, requestId));
        }
    }

    private Path photo(UUID requestId) {
        return directory.resolve(requestId + ".jpg");
    }

    private String status(UUID requestId) {
        return jdbc.queryForObject("SELECT status FROM hand_photo_diagnostics WHERE request_id = ?", String.class, requestId);
    }
}
