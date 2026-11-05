package thor.bridge_tournament.presentation.telegram.handler;

import org.springframework.stereotype.Component;
import thor.bridge_tournament.core.port.input.TournamentResultService;
import thor.bridge_tournament.presentation.html.HtmlProtocolCreator;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;

@Component
public class GetExtendedResultsHandler extends GetTournamentResultsHandler {
    public GetExtendedResultsHandler(TournamentResultService service, HtmlProtocolCreator creator) {
        super(service, creator);
    }

    @Override public TelegramCommand getCommand() { return TelegramCommand.EXTENDED_RESULTS; }
    @Override public String getDescription() { return "Полный отчёт турнира"; }
    @Override protected boolean extended() { return true; }
}
