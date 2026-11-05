package thor.bridge_tournament.core.port.dto.tournament_result;

import java.util.List;

public record TournamentReportDto(TournamentResultsDto results, List<TournamentProtocolDto> protocols,
                                  List<PersonalTournamentResultsDto> personalResults) {
    public TournamentReportDto {
        protocols = List.copyOf(protocols);
        personalResults = List.copyOf(personalResults);
    }
}
