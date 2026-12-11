package thor.bridge_tournament.presentation.telegram;

import java.util.Optional;
import java.util.UUID;

public record TelegramAccountTransferred(long previousTelegramId, long newTelegramId, String username, Optional<UUID> mergedProfile) {
}
