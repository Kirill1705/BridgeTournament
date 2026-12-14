package thor.bridge_tournament.presentation.telegram;

import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;
import org.telegram.telegrambots.meta.api.methods.send.SendDocument;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.movement.MovementBodyNode;
import thor.bridge_tournament.core.port.dto.UserTournamentContextDto;
import thor.bridge_tournament.core.port.dto.movement.MovementDto;
import thor.bridge_tournament.core.port.dto.movement.MovementTemplateDto;
import thor.bridge_tournament.core.port.dto.movement.MovementTemplateSummaryDto;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.presentation.html.HtmlMovementCreator;
import thor.bridge_tournament.presentation.telegram.handler.AddMyMovementHandler;
import thor.bridge_tournament.presentation.telegram.handler.ListMyMovementsHandler;
import thor.bridge_tournament.presentation.telegram.handler.MainCommandHandler;
import thor.bridge_tournament.presentation.telegram.handler.TournamentCommandMenus;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.*;

public class PersonalMovementCommandsTests {
    @Test
    public void profileShowsTheTwoMovementActionsAndExportsOnlyTheSelectedPersonalTemplate() throws Exception {
        UUID author = UUID.randomUUID();
        UUID templateId = UUID.randomUUID();
        String title = "Турнир <проба>";
        UserIdentityService identities = mock(UserIdentityService.class);
        when(identities.resolve(any(), isNull())).thenReturn(Optional.of(author));
        when(identities.getTournamentContexts(any())).thenAnswer(call -> Map.of(call.<List<?>>getArgument(0).getFirst(),
                new UserTournamentContextDto(author, null, null)));
        MovementService movements = mock(MovementService.class);
        MovementDto movement = new MovementDto("team_round_robin", 2, 4,
                List.of(new MovementBodyNode(1, 3, 1, 1, 1), new MovementBodyNode(4, 2, 1, 2, 1)));
        when(movements.getPersonalTemplates(author)).thenReturn(List.of(
                new MovementTemplateSummaryDto(templateId, movement.type(), movement.pairsCount(), movement.roundsCount(), title)));
        when(movements.getPersonalTemplate(author, templateId)).thenReturn(new MovementTemplateDto(templateId, author, null, title, movement));
        MainCommandHandler dispatcher = dispatcherForMenu(identities, TournamentCommandMenus::profileMenu,
                new AddMyMovementHandler(mock(TelegramFileUtils.class), movements),
                new ListMyMovementsHandler(movements, new HtmlMovementCreator()));
        TelegramClient client = mock(TelegramClient.class);
        Map<String, String> files = new LinkedHashMap<>();
        when(client.execute(any(SendDocument.class))).thenAnswer(call -> {
            SendDocument file = call.getArgument(0);
            files.put(file.getDocument().getMediaName(),
                    new String(file.getDocument().getNewMediaStream().readAllBytes(), StandardCharsets.UTF_8));
            return null;
        });

        UserSession session = dispatcher.handle(message("/profile"), client, "profile").orElseThrow();
        assertFalse(session.handleMessage(menuAction(client, TelegramCommand.MY_MOVEMENTS.getName()), client));
        assertEquals(List.of("Добавить движение", "Посмотреть свои движения"),
                selectionButtons(client).stream().map(button -> button.getText()).toList());
        assertFalse(session.handleMessage(menuAction(client, TelegramCommand.LIST_MY_MOVEMENTS.getName()), client));
        String chosen = selectionButton(client, ":movement:" + templateId);
        Update foreign = callback(chosen);
        foreign.getCallbackQuery().setFrom(new User(42L, "Другой", false));
        assertFalse(session.handleMessage(foreign, client));
        verify(movements, never()).getPersonalTemplate(any(), any());
        assertTrue(session.handleMessage(callback(chosen), client));

        assertEquals(List.of("movement.html", "movement.json"), new ArrayList<>(files.keySet()));
        assertEquals(title, Jsoup.parse(files.get("movement.html")).selectFirst("h1").text());
        assertEquals(List.of("2", "1", "3", "1"), Jsoup.parse(files.get("movement.html"))
                .select("#round-1 tbody tr").first().children().eachText());
        MovementTemplateFile json = MovementTemplateFile.read(files.get("movement.json"));
        assertEquals(title, json.description());
        assertEquals(movement, json.movement());
    }
}
