package thor.bridge_tournament.presentation.telegram;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.presentation.telegram.session.state.tournament.PairSelectionInput;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.*;

public class PairSelectionInputTests {
    private final PairDto first = pair("Иванов", "first", "Петров", "partner");
    private final PairDto second = pair("Иванов", "second", "Смирнов", "other");
    private final List<PairDto> pairs = List.of(first, second);
    private final PairSelectionInput input = new PairSelectionInput();
    private final TelegramClient client = mock(TelegramClient.class);

    @ParameterizedTest
    @ValueSource(strings = {"@first", "@PARTNER", "@@partner"})
    public void usernameOfEitherPlayerSelectsThePair(String query) throws Exception {
        assertEquals(first, input.handle(message(query), client, pairs).value());
    }

    @Test
    public void surnameShowsMatchingPairsWithInitialsAndRequiresButtonSelection() throws Exception {
        assertNull(input.handle(message("иванов"), client, pairs).value());
        input.sendInfo(client, 100L, "Выберите пару", pairs);
        List<InlineKeyboardButton> buttons = selectionButtons(client);
        assertEquals(2, buttons.stream().filter(button -> button.getCallbackData().contains(":pair:")).count());
        assertTrue(buttons.stream().anyMatch(button -> button.getText().contains("Иванов И. — Смирнов И.")));
        assertTrue(buttons.stream().noneMatch(button -> button.getText().contains("@")));
        assertEquals(second, input.handle(callback(selectionButton(client, ":pair:" + second.id())), client, pairs).value());
    }

    @Test
    public void textAndForgedButtonsCannotSelectUnavailablePairAndOldSearchButtonsExpire() throws Exception {
        assertNull(input.handle(message("@second"), client, List.of(first)).value());
        input.sendInfo(client, 100L, "Выберите пару", pairs);
        String old = selectionButton(client, ":pair:" + first.id());
        assertNull(input.handle(callback(old.replace(first.id().toString(), UUID.randomUUID().toString())), client, pairs).value());
        input.handle(message("Смирнов"), client, pairs);
        assertNull(input.handle(callback(old), client, pairs).value());
        input.sendInfo(client, 100L, "Выберите пару", pairs);
        assertEquals(second, input.handle(callback(selectionButton(client, ":pair:" + second.id())), client, pairs).value());
    }

    private PairDto pair(String surname, String username, String otherSurname, String otherUsername) {
        return new PairDto(UUID.randomUUID(), user(surname, username), user(otherSurname, otherUsername));
    }

    private UserDto user(String surname, String username) {
        return new UserDto(UUID.randomUUID(), username, "Иван", surname, 5d);
    }
}
