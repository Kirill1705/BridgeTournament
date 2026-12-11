package thor.bridge_tournament.presentation.telegram;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import thor.bridge_tournament.presentation.telegram.exception.TelegramAdminAccessException;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

@Component
public class TelegramAdminAccess {
    private final Set<String> usernames;

    public TelegramAdminAccess(@Value("${bot.admin-usernames:}") List<String> usernames) {
        this.usernames = usernames.stream().map(TelegramAdminAccess::normalize)
                .filter(name -> !name.isBlank()).collect(Collectors.toUnmodifiableSet());
    }

    public boolean isAdmin(Update update) {
        User user = TelegramUtils.getUser(update);
        return user != null && isAdmin(user.getUserName());
    }

    public boolean isAdmin(String username) {
        return usernames.contains(normalize(username));
    }

    public void requireAdmin(Update update) {
        if (!isAdmin(update)) {
            throw new TelegramAdminAccessException();
        }
    }

    private static String normalize(String username) {
        return username == null ? "" : username.strip().replaceFirst("^@+", "").toLowerCase(Locale.ROOT);
    }
}
