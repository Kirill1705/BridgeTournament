package thor.bridge_tournament.presentation.telegram.session;

import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.core.port.input.TournamentEntryOptionsService;
import thor.bridge_tournament.core.port.input.TournamentBoardEntryService;
import thor.bridge_tournament.core.port.dto.tournament.TournamentEntryContextDto;
import thor.bridge_tournament.presentation.telegram.session.state.entry.AddTournamentEntryBoardNumberState;
import thor.bridge_tournament.presentation.telegram.session.state.entry.FreeTournamentEntryBoardState;
import thor.bridge_tournament.presentation.telegram.session.state.entry.FreeTournamentEntryBoardState.Mode;
import thor.bridge_tournament.presentation.telegram.session.state.SessionState;
import thor.bridge_tournament.presentation.telegram.session.state.entry.data.AddEntryData;

import java.util.UUID;

public class AddTournamentEntrySession extends AbstractAddEntrySession {
    private final TournamentBoardEntryService service;
    private final boolean outsideMovement;

    public AddTournamentEntrySession(Update update, TelegramClient client, TournamentBoardEntryService service,
                                     MovementService movements, UUID userId, TournamentEntryContextDto context,
                                     TournamentEntryOptionsService options) {
        this(update, client, service, userId, context.withMovement()
                ? new AddTournamentEntryBoardNumberState(movements, userId)
                : new FreeTournamentEntryBoardState(options, userId, Mode.PLAYER), false);
    }

    private AddTournamentEntrySession(Update update, TelegramClient client, TournamentBoardEntryService service,
                                      UUID userId, SessionState<AddEntryData> boardState, boolean outsideMovement) {
        super(update, client, userId, boardState, createData());
        this.service = service;
        this.outsideMovement = outsideMovement;
    }

    public static AddTournamentEntrySession outsideMovement(Update update, TelegramClient client,
                                                            TournamentBoardEntryService service, UUID userId,
                                                            TournamentEntryOptionsService options) {
        return new AddTournamentEntrySession(update, client, service, userId,
                new FreeTournamentEntryBoardState(options, userId, Mode.OUTSIDE_MOVEMENT), true);
    }

    private static AddEntryData createData() {
        var data = new AddEntryData();
        data.setBoardLabel("Номер сдачи");
        return data;
    }

    @Override
    protected PairBoardResult saveEntry(RawBoardEntry entry) {
        AddEntryData data = getData();
        if (outsideMovement) {
            return service.addTournamentBoardEntryOutsideMovement(userId, data.getBoardNumber(), entry,
                    data.getOpponent().id(), data.getPairSide());
        }
        if (data.getOpponent() == null) {
            return service.addTournamentBoardEntryForPlayer(userId, data.getBoardNumber(), entry, null);
        }
        return service.addTournamentBoardEntryForPlayer(userId, data.getBoardNumber(), entry, data.getOpponent().id(), data.getPairSide());
    }
}
