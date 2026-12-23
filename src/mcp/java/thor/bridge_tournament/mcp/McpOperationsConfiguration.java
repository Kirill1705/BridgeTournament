package thor.bridge_tournament.mcp;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;
import thor.bridge_tournament.core.domain.BoardAccess;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.output.PbnReader;
import thor.bridge_tournament.core.port.output.repository.BoardEntryRepository;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentNodeRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentTeamRepository;
import thor.bridge_tournament.core.service.access.TournamentOperationsAccess;
import thor.bridge_tournament.core.service.access.TournamentOperationsQueries;
import thor.bridge_tournament.core.service.access.TournamentOperationsPlans;

@Configuration(proxyBeanMethods = false)
@Profile(McpApplication.PROFILE)
@Import({TournamentOperationsAccess.class, TournamentOperationsQueries.class})
public class McpOperationsConfiguration {
    @Bean
    public TournamentOperationsPlans tournamentOperationsPlans(
            TournamentOperationsQueries queries, TournamentOperationsAccess access, CurrentTournamentManager current,
            TournamentService tournaments,
            BoardAccess boardAccess, BoardRepository boards, BoardEntryRepository entries, TournamentNodeRepository nodes,
            TournamentTeamRepository teams, PbnReader pbn) {
        return new TournamentOperationsPlans(queries, access, current, tournaments, boardAccess, boards, entries, nodes, teams, pbn);
    }
}
