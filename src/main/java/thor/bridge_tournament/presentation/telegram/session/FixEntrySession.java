package thor.bridge_tournament.presentation.telegram.session;

import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.board.BoardEntryEditDto;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.input.BoardEntryEditService;
import thor.bridge_tournament.core.domain.board.PairSide;
import thor.bridge_tournament.presentation.telegram.session.state.entry.ConfirmAddEntryState;
import thor.bridge_tournament.presentation.telegram.session.state.entry.ContractAddEntryState;
import thor.bridge_tournament.presentation.telegram.session.state.entry.LeadAddEntryState;
import thor.bridge_tournament.presentation.telegram.session.state.entry.ResultAddEntryState;
import thor.bridge_tournament.presentation.telegram.session.state.entry.data.AddEntryData;
import thor.bridge_tournament.presentation.telegram.session.state.entry.data.Suit;

import java.util.Arrays;
import java.util.Locale;
import java.util.UUID;

public class FixEntrySession extends AbstractAddEntrySession {
    private final BoardEntryEditService service;
    private final UUID entryId;
    private final int revision;

    public FixEntrySession(Update update, TelegramClient client, BoardEntryEditService service,
                           UUID userId, BoardEntryEditDto saved) {
        super(update, client, userId, confirmation(saved), restore(saved));
        this.service = service;
        this.entryId = saved.entry().id();
        this.revision = saved.entry().revision();
    }

    private static ConfirmAddEntryState confirmation(BoardEntryEditDto saved) {
        // null is the boundary of this wizard: /fix cannot change the board or the pairs.
        var contract = new ContractAddEntryState(null);
        return saved.entry().contract().equalsIgnoreCase("pass") ? new ConfirmAddEntryState(contract)
                : new ConfirmAddEntryState(new ResultAddEntryState(new LeadAddEntryState(contract)));
    }

    private static AddEntryData restore(BoardEntryEditDto saved) {
        BoardEntryDto entry = saved.entry();
        var data = new AddEntryData();
        data.setBoardLabel(saved.tournamentEntry() ? "Номер сдачи" : "Идентификатор сдачи");
        data.setBoardNumber(saved.tournamentEntry() ? entry.board().number() : entry.board().id());
        data.setCountType(saved.countType());
        if (saved.tournamentEntry()) {
            if (saved.directorEntry()) {
                data.setFirstPairPlayer(entry.ns().firstPlayer());
                data.setSecondPairPlayer(entry.ew().firstPlayer());
            } else {
                boolean ns = entry.ns().firstPlayer().id().equals(entry.writer().id())
                        || entry.ns().secondPlayer().id().equals(entry.writer().id());
                data.setPairSide(ns ? PairSide.NS : PairSide.EW);
                data.setOpponent((ns ? entry.ew() : entry.ns()).firstPlayer());
            }
        }
        String contract = entry.contract().toUpperCase(Locale.ROOT);
        if (contract.equals("PASS")) {
            data.setModifier("pass");
            return data;
        }
        int modifier = contract.indexOf('X');
        if (modifier < 0) {
            modifier = contract.length();
        }
        data.setDenomination(Integer.parseInt(contract.substring(0, 1)));
        data.setContractSuit(suit(contract.substring(1, modifier)));
        data.setModifier(contract.substring(modifier).toLowerCase(Locale.ROOT));
        data.setDeclarer(entry.declarer().toUpperCase(Locale.ROOT));
        if (entry.lead() != null) {
            data.setCardSuit(suit(entry.lead().substring(0, 1)));
            data.setNominal(entry.lead().substring(1).toUpperCase(Locale.ROOT));
        }
        data.setSign(entry.result() == 0 ? "=" : entry.result() > 0 ? "+" : "-");
        data.setResult(entry.result() == 0 ? null : Math.abs(entry.result()));
        return data;
    }

    private static Suit suit(String standard) {
        return Arrays.stream(Suit.values()).filter(suit -> suit.toStandardString().equalsIgnoreCase(standard))
                .findFirst().orElseThrow();
    }

    @Override
    protected PairBoardResult saveEntry(RawBoardEntry entry) {
        return service.updateLastEntry(userId, entryId, revision, entry);
    }
}
