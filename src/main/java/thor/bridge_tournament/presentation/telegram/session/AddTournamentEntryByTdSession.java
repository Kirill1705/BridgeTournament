package thor.bridge_tournament.presentation.telegram.session;

import lombok.extern.slf4j.Slf4j;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.core.port.input.TournamentBoardEntryService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.TournamentEntryOptionsService;
import thor.bridge_tournament.core.port.input.TournamentEntryOptionsService.DirectorEntryContext;
import thor.bridge_tournament.core.exception.TournamentEntryConflictException;
import thor.bridge_tournament.core.port.dto.tournament.TournamentEntryConflictDto;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.session.state.entry.ConfirmTournamentEntryConflictState;
import thor.bridge_tournament.presentation.telegram.session.state.entry.FreeTournamentEntryBoardState;
import thor.bridge_tournament.presentation.telegram.session.state.entry.FreeTournamentEntryBoardState.Mode;
import thor.bridge_tournament.presentation.telegram.session.state.entry.AddTournamentEntryByTdPlayersState;
import thor.bridge_tournament.presentation.telegram.session.state.entry.data.AddEntryData;

import java.util.UUID;
import java.util.List;

@Slf4j
public class AddTournamentEntryByTdSession extends AbstractAddEntrySession {
    private final TournamentBoardEntryService service;
    private List<TournamentEntryConflictDto> confirmedConflicts = List.of();

    public AddTournamentEntryByTdSession(Update update, TelegramClient client, TournamentBoardEntryService service,
                                         TournamentService tournaments, UUID tdId,
                                         TournamentEntryOptionsService options, DirectorEntryContext context) {
        super(update, client, tdId, context.withMovement() && !context.correctionOnly()
                ? new AddTournamentEntryByTdPlayersState(tournaments, tdId)
                : new FreeTournamentEntryBoardState(options, tdId, context.correctionOnly() ? Mode.DIRECTOR_CORRECTION : Mode.DIRECTOR), createData());
        this.service = service;
    }

    private static AddEntryData createData() {
        var data = new AddEntryData();
        data.setBoardLabel("Номер сдачи");
        return data;
    }

    @Override
    protected PairBoardResult saveEntry(RawBoardEntry entry) {
        AddEntryData data = getData();
        if (!confirmedConflicts.isEmpty()) {
            return service.addTournamentBoardEntryByTd(userId, data.getBoardNumber(), entry,
                    data.getFirstPairPlayer().id(), data.getSecondPairPlayer().id(), confirmedConflicts);
        }
        return service.addTournamentBoardEntryByTd(userId, data.getBoardNumber(), entry,
                data.getFirstPairPlayer().id(), data.getSecondPairPlayer().id());
    }

    @Override
    public boolean handleMessage(Update update, TelegramClient client) {
        try {
            return super.handleMessage(update, client);
        } catch (TournamentEntryConflictException conflict) {
            boolean changed = !confirmedConflicts.isEmpty();
            confirmedConflicts = List.of();
            var state = new ConfirmTournamentEntryConflictState(conflict, confirmed -> confirmedConflicts = confirmed, changed);
            updateState(state);
            try {
                state.sendInfo(client, TelegramUtils.getChatId(update), getData());
            } catch (TelegramApiException error) {
                log.warn("Не удалось отправить подтверждение замены встреч судье {}", userId, error);
            }
            return false;
        }
    }
}
