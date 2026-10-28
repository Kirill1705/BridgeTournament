package thor.bridge_tournament.core.service;

import lombok.RequiredArgsConstructor;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.mapping.TournamentMapper;
import thor.bridge_tournament.core.mapping.DealMapper;
import thor.bridge_tournament.core.port.input.BoardDealService;
import thor.bridge_tournament.core.port.dto.board.DealDto;
import thor.bridge_tournament.core.port.output.PbnReader;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;

import java.util.HashMap;
import java.util.UUID;

@RequiredArgsConstructor
public class BoardDealServiceImpl implements BoardDealService {
    private final CurrentTournamentManager current;
    private final BoardRepository boards;
    private final PbnReader reader;
    private final TransactionalManager transactions;

    @Override
    public int addPbn(UUID tdId, String pbn) {
        var deals = reader.read(pbn);
        return transactions.executeTransactional(() -> {
            var tournament = TournamentMapper.fromDto(current.getTournamentRepository()
                    .getByIdForUpdate(current.getByTd(tdId).getUuid()));
            tournament.checkDirector(tdId);
            var updates = new HashMap<Integer, DealDto>();
            for (var board : boards.getBoardsForTournament(tournament.getUuid())) {
                var deal = deals.get(board.number());
                if (deal != null && tournament.canSetDeal(board.deal() != null)) {
                    updates.put(board.id(), DealMapper.toDto(DealMapper.fromDto(deal)));
                }
            }
            boards.saveDeals(updates);
            return updates.size();
        });
    }
}
