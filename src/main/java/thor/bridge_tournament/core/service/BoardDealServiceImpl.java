package thor.bridge_tournament.core.service;

import lombok.RequiredArgsConstructor;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.board.Board;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.mapping.BoardMapper;
import thor.bridge_tournament.core.mapping.TournamentMapper;
import thor.bridge_tournament.core.mapping.DealMapper;
import thor.bridge_tournament.core.mapping.DoubleDummyMapper;
import thor.bridge_tournament.core.port.input.BoardDealService;
import thor.bridge_tournament.core.port.dto.board.BoardDetailsDto;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.DealDto;
import thor.bridge_tournament.core.port.dto.board.DoubleDummyDto;
import thor.bridge_tournament.core.port.output.PbnReader;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;

import java.util.HashMap;
import java.util.ArrayList;
import java.util.UUID;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.Map;
import java.util.Set;

@RequiredArgsConstructor
public class BoardDealServiceImpl implements BoardDealService {
    private final CurrentTournamentManager current;
    private final BoardRepository boards;
    private final PbnReader reader;
    private final TransactionalManager transactions;

    @Override
    public int addPbn(UUID tdId, String pbn) {
        Map<Integer, BoardDetailsDto> deals = reader.read(pbn);
        return transactions.executeTransactional(() -> {
            Tournament tournament = TournamentMapper.fromDto(current.getTournamentRepository()
                    .getByIdForUpdate(current.getByTd(tdId).getUuid()));
            tournament.checkDirector(tdId);
            var tournamentBoards = new ArrayList<>(boards.getBoardsForTournament(tournament.getUuid()));
            if (!tournament.isWithMovement()) {
                Set<Integer> numbers = tournamentBoards.stream().map(BoardDto::number).collect(Collectors.toSet());
                for (int number : deals.keySet()) {
                    if (!numbers.contains(number)) tournamentBoards.add(addBoard(tournament.getUuid(), number));
                }
            }
            var updates = new HashMap<Integer, BoardDetailsDto>();
            for (BoardDto board : tournamentBoards) {
                BoardDetailsDto incoming = deals.get(board.number());
                if (incoming == null) continue;
                DealDto deal = DealMapper.toDto(DealMapper.fromDto(incoming.deal()));
                DoubleDummyDto analysis = DoubleDummyMapper.toDto(DoubleDummyMapper.fromDto(incoming.doubleDummy()));
                boolean dealChanged = deal != null && !Objects.equals(board.deal(), deal);
                boolean setDeal = deal != null && tournament.canSetDeal(board.deal() != null);
                // A table from a different deal cannot be attached to a frozen board.
                if (dealChanged && !setDeal) continue;
                boolean setAnalysis = analysis != null && tournament.canSetDeal(board.doubleDummy() != null);
                if (!setDeal && !setAnalysis) continue;
                if (!setAnalysis) analysis = dealChanged && board.deal() != null ? null : board.doubleDummy();
                updates.put(board.id(), new BoardDetailsDto(setDeal ? deal : board.deal(), analysis));
            }
            boards.saveDetails(updates);
            return updates.size();
        });
    }

    private BoardDto addBoard(UUID tournamentId, int number) {
        var board = new Board(number);
        int id = boards.save(BoardMapper.toDto(board));
        boards.addBoardToTournament(id, tournamentId);
        return BoardMapper.toDto(new Board(id, number, board.getDealer(), board.getVulnerable()));
    }
}
