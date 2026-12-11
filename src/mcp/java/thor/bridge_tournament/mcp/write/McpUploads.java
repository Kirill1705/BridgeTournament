package thor.bridge_tournament.mcp.write;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import thor.bridge_tournament.mcp.McpApplication;
import thor.bridge_tournament.mcp.McpToolCatalog.ToolError;

import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@Component
@Profile(McpApplication.PROFILE)
public class McpUploads {
    public static final String PBN = "application/x-pbn";
    public static final String JPEG = "image/jpeg";
    public static final String PNG = "image/png";
    private static final Duration LIFETIME = Duration.ofHours(1);
    private static final int CAPACITY = 16;
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private final Map<UUID, Upload> uploads = new HashMap<>();

    public synchronized UUID add(UUID actor, String type, String base64) {
        if (base64.length() > ((MAX_BYTES + 2) / 3) * 4) {
            throw new ToolError("FILE_TOO_LARGE", "Максимальный размер файла — 4 МБ.");
        }
        byte[] content = Base64.getDecoder().decode(base64);
        if (content.length == 0 || content.length > MAX_BYTES) {
            throw new ToolError("FILE_TOO_LARGE", "Размер файла должен быть от одного байта до 4 МБ.");
        }
        Instant now = Instant.now();
        uploads.values().removeIf(item -> !item.expiresAt().isAfter(now));
        if (uploads.size() >= CAPACITY) throw new ToolError("UPLOADS_BUSY", "Хранилище загрузок занято. Повторите позже.");
        UUID id = UUID.randomUUID();
        uploads.put(id, new Upload(actor, type, content, now.plus(LIFETIME)));
        return id;
    }

    public synchronized Upload get(UUID actor, UUID id) {
        Upload upload = uploads.get(id);
        if (upload == null || !upload.owner().equals(actor) || !upload.expiresAt().isAfter(Instant.now())) {
            throw new ToolError("UPLOAD_UNAVAILABLE", "Загрузка недоступна или истекла.");
        }
        return upload;
    }

    public record Upload(UUID owner, String type, byte[] bytes, Instant expiresAt) {}
}
