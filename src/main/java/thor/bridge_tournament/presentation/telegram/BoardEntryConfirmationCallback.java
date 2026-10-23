package thor.bridge_tournament.presentation.telegram;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Versioned payload; the input service authorizes the clicking opponent and applies the decision. */
public record BoardEntryConfirmationCallback(UUID entryId, Action action, int revision) {
    public enum Action { CONFIRM, REJECT }

    public BoardEntryConfirmationCallback {
        Objects.requireNonNull(entryId);
        Objects.requireNonNull(action);
        if (revision < 0) {
            throw new IllegalArgumentException("Negative result revision");
        }
    }

    public BoardEntryConfirmationCallback(UUID entryId, Action action) {
        this(entryId, action, 0);
    }

    public String encode() {
        return "entry:" + (action == Action.CONFIRM ? "confirm:" : "reject:") + entryId + ":" + revision;
    }

    public static Optional<BoardEntryConfirmationCallback> parse(String data) {
        if (data == null) {
            return Optional.empty();
        }
        String[] parts = data.split(":", -1);
        if ((parts.length != 3 && parts.length != 4) || !parts[0].equals("entry")) {
            return Optional.empty();
        }
        Action action = switch (parts[1]) {
            case "confirm" -> Action.CONFIRM;
            case "reject" -> Action.REJECT;
            default -> null;
        };
        if (action == null) {
            return Optional.empty();
        }
        try {
            UUID entryId = UUID.fromString(parts[2]);
            if (!entryId.toString().equalsIgnoreCase(parts[2])) {
                return Optional.empty();
            }
            int revision = parts.length == 4 ? Integer.parseInt(parts[3]) : 0;
            return Optional.of(new BoardEntryConfirmationCallback(entryId, action, revision));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
