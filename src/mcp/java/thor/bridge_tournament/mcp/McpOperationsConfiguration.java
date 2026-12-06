package thor.bridge_tournament.mcp;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import thor.bridge_tournament.core.domain.BoardAccess;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.port.input.BoardProtocolService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.output.PbnReader;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.BoardEntryRepository;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;
import thor.bridge_tournament.core.port.output.repository.MovementRepository;
import thor.bridge_tournament.core.port.output.repository.PairRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentNodeRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentSettingsRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentTeamRepository;
import thor.bridge_tournament.core.service.access.TournamentOperationsAccess;
import thor.bridge_tournament.core.service.access.TournamentOperationsQueries;
import thor.bridge_tournament.core.service.access.TournamentOperationsPlans;

@Configuration(proxyBeanMethods = false)
@Profile(McpApplication.PROFILE)
public class McpOperationsConfiguration {
    @Bean
    public TournamentOperationsAccess tournamentOperationsAccess(CurrentTournamentManager current, TransactionalManager transactions) {
        return new TournamentOperationsAccess(current, transactions);
    }

    @Bean
    public TournamentOperationsQueries tournamentOperationsQueries(
            TournamentOperationsAccess access, CurrentTournamentManager current, TournamentService tournaments,
            PairRepository pairs, TournamentTeamRepository teams, TournamentSettingsRepository settings, BoardRepository boards,
            BoardEntryRepository entries, TournamentNodeRepository nodes, MovementRepository movements, BoardProtocolService protocols) {
        return new TournamentOperationsQueries(access, current, tournaments, pairs, teams, settings, boards, entries, nodes, movements, protocols);
    }

    @Bean
    public TournamentOperationsPlans tournamentOperationsPlans(
            TournamentOperationsQueries queries, TournamentOperationsAccess access, CurrentTournamentManager current,
            BoardAccess boardAccess, BoardRepository boards, BoardEntryRepository entries, TournamentNodeRepository nodes,
            TournamentTeamRepository teams, PbnReader pbn) {
        return new TournamentOperationsPlans(queries, access, current, boardAccess, boards, entries, nodes, teams, pbn);
    }
}
