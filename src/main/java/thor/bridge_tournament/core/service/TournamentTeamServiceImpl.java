package thor.bridge_tournament.core.service;

import lombok.RequiredArgsConstructor;
import thor.bridge_tournament.core.domain.BoardEntryResults;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.TournamentScoring;
import thor.bridge_tournament.core.domain.board.BoardEntryStatus;
import thor.bridge_tournament.core.domain.settings.TournamentSettings;
import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.domain.tournament.TeamTournamentCalculator;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.TeamMembershipException;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.exception.TournamentModeException;
import thor.bridge_tournament.core.exception.TournamentNotFoundException;
import thor.bridge_tournament.core.exception.TournamentParticipationException;
import thor.bridge_tournament.core.exception.TournamentSelectionChangedException;
import thor.bridge_tournament.core.mapping.TournamentMapper;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentChoiceDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentTeamDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TeamBoardProtocolDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TeamBoardProtocolDto.Table;
import thor.bridge_tournament.core.port.dto.tournament_result.TeamTournamentReportDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TeamTournamentReportDto.Match;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;
import thor.bridge_tournament.core.port.input.TournamentTeamService;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.BoardEntryRepository;
import thor.bridge_tournament.core.port.output.repository.PairRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentSettingsRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentTeamRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentTeamRepository.Team;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@RequiredArgsConstructor
public class TournamentTeamServiceImpl implements TournamentTeamService {
    private final CurrentTournamentManager current;
    private final TournamentSettingsRepository settings;
    private final TournamentTeamRepository teams;
    private final PairRepository pairs;
    private final BoardEntryRepository entries;
    private final TournamentScoring scoring;
    private final TransactionalManager transactions;
    private final TeamTournamentCalculator calculator = new TeamTournamentCalculator();

    @Override
    public RegistrationOptions registrationOptions(UUID userId, Role role) {
        Tournament tournament = currentTournament(userId, role);
        checkRegistrationAvailable(tournament, role);
        UUID tournamentId = tournament.getUuid();
        List<PairDto> participants = participants(tournamentId);
        if (role == Role.DIRECTOR) {
            return new RegistrationOptions(tournamentId, null, participants, tournament.isTeamMovement());
        }
        UUID ownPairId = pairOf(participants, tournamentId, userId).id();
        Set<UUID> registered = teams.findByTournamentId(tournamentId).stream()
                .flatMap(team -> Stream.of(team.firstPairId(), team.secondPairId())).collect(Collectors.toSet());
        if (registered.contains(ownPairId)) {
            throw new TeamMembershipException(tournamentId, TeamMembershipException.Reason.ALREADY_REGISTERED);
        }
        return new RegistrationOptions(tournamentId, ownPairId, participants.stream()
                .filter(pair -> !pair.id().equals(ownPairId) && !registered.contains(pair.id())).toList(), false);
    }

    @Override
    public List<TournamentTeamDto> register(UUID userId, Role role, UUID tournamentId, UUID firstPairId, UUID secondPairId,
                                            String name, Set<UUID> confirmedTeamIds) {
        String title = requireName(name);
        return transactions.executeTransactional(() -> {
            Tournament tournament = lockCurrentTournament(userId, role, tournamentId);
            checkRegistrationAvailable(tournament, role);
            if (firstPairId.equals(secondPairId)) {
                throw new DomainValidationException("В команде должны быть две разные пары.");
            }
            Map<UUID, PairDto> participants = byId(participants(tournamentId));
            PairDto first = participants.get(firstPairId);
            if (first == null || !participants.containsKey(secondPairId)) {
                throw new DomainValidationException("Обе пары должны участвовать в текущем турнире.");
            }
            if (role == Role.PLAYER && !containsPlayer(first, userId)) {
                throw new TournamentAccessException(tournamentId, TournamentAccessException.Reason.OWN_PAIR_REQUIRED);
            }
            List<Team> conflicts = teams.findByTournamentId(tournamentId).stream()
                    .filter(team -> team.contains(firstPairId) || team.contains(secondPairId)).toList();
            if (!conflicts.isEmpty()) {
                if (role == Role.PLAYER) {
                    throw new TeamMembershipException(tournamentId, TeamMembershipException.Reason.PAIR_ALREADY_IN_TEAM);
                }
                Set<UUID> conflictsIds = conflicts.stream().map(Team::id).collect(Collectors.toSet());
                if (!confirmedTeamIds.equals(conflictsIds)) {
                    return conflicts.stream().map(team -> toDto(team, participants)).toList();
                }
                teams.delete(tournamentId, conflictsIds);
            }
            teams.add(tournamentId, new Team(UUID.randomUUID(), title, firstPairId, secondPairId));
            return List.of();
        });
    }

    @Override
    public TournamentTeamDto leave(UUID playerId) {
        UUID tournamentId = currentTournament(playerId, Role.PLAYER).getUuid();
        return transactions.executeTransactional(() -> {
            Tournament tournament = lockCurrentTournament(playerId, Role.PLAYER, tournamentId);
            checkTeamRosterCanChange(tournament);
            tournament.checkParticipantsCanBeChanged();
            UUID pairId = pairOf(participants(tournamentId), tournamentId, playerId).id();
            Team team = teams.findByTournamentId(tournamentId).stream().filter(candidate -> candidate.contains(pairId))
                    .findFirst().orElseThrow(() -> new TeamMembershipException(tournamentId, TeamMembershipException.Reason.PAIR_NOT_IN_TEAM));
            return removeTeam(tournamentId, team);
        });
    }

    @Override
    public DissolutionOptions dissolutionOptions(UUID directorId) {
        Tournament tournament = currentTournament(directorId, Role.DIRECTOR);
        tournament.checkParticipantsCanBeChanged();
        return new DissolutionOptions(tournament.getUuid(), tournamentTeams(tournament.getUuid()), tournament.isTeamMovement());
    }

    @Override
    public TournamentTeamDto dissolve(UUID directorId, UUID tournamentId, UUID teamId) {
        return transactions.executeTransactional(() -> {
            Tournament tournament = lockCurrentTournament(directorId, Role.DIRECTOR, tournamentId);
            tournament.checkParticipantsCanBeChanged();
            Team team = teams.findByTournamentId(tournamentId).stream().filter(candidate -> candidate.id().equals(teamId))
                    .findFirst().orElseThrow(() -> new TeamMembershipException(tournamentId, TeamMembershipException.Reason.TEAM_DISSOLVED));
            return removeTeam(tournamentId, team);
        });
    }

    @Override
    public UUID resultTournamentId(UUID userId) {
        return tournamentForResults(userId).getUuid();
    }

    @Override
    public List<TournamentChoiceDto> getTournamentChoices(UUID userId) {
        return current.getChoices(userId);
    }

    @Override
    public TeamTournamentReportDto getReport(UUID userId, UUID tournamentId, Optional<CountType> scoringOverride) {
        Tournament tournament = current.getSelected(userId, tournamentId, false);
        checkSupportsTeams(tournament);
        return buildReport(userId, tournament, scoringOverride);
    }

    @Override
    public TeamTournamentReportDto getReportIfTeamsEnabled(UUID userId, UUID tournamentId, Optional<CountType> scoringOverride) {
        Tournament tournament = current.getSelected(userId, tournamentId, false);
        if (!teamsEnabled(tournamentId)) {
            throw new TournamentModeException(tournamentId, TournamentModeException.Requirement.TEAMS_ENABLED);
        }
        return buildReport(userId, tournament, scoringOverride);
    }

    private TeamTournamentReportDto buildReport(UUID userId, Tournament tournament, Optional<CountType> scoringOverride) {
        tournament.checkResultsAvailable(userId);
        UUID tournamentId = tournament.getUuid();
        CountType countType = scoringOverride.orElseGet(tournament::getCountType);
        List<TournamentTeamDto> selectedTeams = tournamentTeams(tournamentId);
        Map<BoardEntryDto, Double> protocol = BoardEntryResults.calculateProtocol(entries.findByTournamentId(tournamentId),
                scoring.createCalculator(tournamentId, countType));
        List<BoardDto> boards = protocol.keySet().stream().map(BoardEntryDto::board).distinct().toList();
        List<TournamentProtocolDto> protocols = BoardEntryResults.tournamentProtocols(boards, protocol, countType.getFormatStandardName());
        return calculator.calculate(TournamentMapper.toDto(tournament, countType), selectedTeams, protocols);
    }

    @Override
    public Map<UUID, TeamBoardProtocolDto> boardProtocols(TournamentDto tournament, TournamentProtocolDto protocol,
                                                          Set<UUID> viewers) {
        if (viewers.isEmpty() || !supportsTeams(tournament.id(), tournament.teamMovement())) {
            return Map.of();
        }
        List<TournamentTeamDto> roster = tournamentTeams(tournament.id());
        List<BoardEntryDto> approved = protocol.protocol().keySet().stream()
                .filter(row -> row.status() == BoardEntryStatus.APPROVED && row.ns() != null && row.ew() != null).toList();
        Map<UUID, Integer> boardPoints = teamBoardPoints(roster, protocol);
        Map<UUID, TeamBoardProtocolDto> sections = new HashMap<>();
        for (TournamentTeamDto team : roster) {
            List<UUID> members = viewers.stream()
                    .filter(user -> containsPlayer(team.firstPair(), user) || containsPlayer(team.secondPair(), user)).toList();
            if (members.isEmpty()) {
                continue;
            }
            Table first = new Table(team.firstPair(), uniqueBoardEntry(approved, team.firstPair()));
            Table second = new Table(team.secondPair(), uniqueBoardEntry(approved, team.secondPair()));
            Integer points = first.entry() == null || second.entry() == null ? null : boardPoints.get(team.id());
            for (UUID member : members) {
                boolean firstIsOwn = containsPlayer(first.pair(), member);
                sections.put(member, new TeamBoardProtocolDto(team.name(), firstIsOwn ? first : second,
                        firstIsOwn ? second : first, points));
            }
        }
        return sections;
    }

    private BoardEntryDto uniqueBoardEntry(List<BoardEntryDto> approved, PairDto pair) {
        List<BoardEntryDto> rows = approved.stream()
                .filter(row -> row.ns().id().equals(pair.id()) || row.ew().id().equals(pair.id())).limit(2).toList();
        return rows.size() == 1 ? rows.getFirst() : null;
    }

    private Map<UUID, Integer> teamBoardPoints(List<TournamentTeamDto> roster, TournamentProtocolDto protocol) {
        CountType countType = CountType.fromStandardName(protocol.countType());
        Map<UUID, Integer> points = new HashMap<>();
        for (Match match : calculator.matches(roster, List.of(protocol), countType)) {
            if (match.hasScoredBoards()) {
                int home = match.homePoints();
                int away = match.awayPoints();
                points.put(match.home().id(), countType == CountType.MP ? home : home - away);
                points.put(match.away().id(), countType == CountType.MP ? away : away - home);
            }
        }
        return points;
    }

    private Tournament tournamentForResults(UUID userId) {
        Tournament player = findCurrentTournament(userId, Role.PLAYER);
        if (player != null && supportsTeams(player) && player.resultsAvailable(userId)) {
            return player;
        }
        Tournament director = findCurrentTournament(userId, Role.DIRECTOR);
        if (director != null && supportsTeams(director)) {
            director.checkDirector(userId);
            return director;
        }
        Tournament tournament = player != null ? player : director;
        if (tournament == null) {
            throw new TournamentNotFoundException(userId);
        }
        checkSupportsTeams(tournament);
        tournament.checkResultsAvailable(userId);
        return tournament;
    }

    private Tournament findCurrentTournament(UUID userId, Role role) {
        try {
            return role == Role.DIRECTOR ? current.getByTd(userId) : current.getByPlayerId(userId);
        } catch (TournamentNotFoundException ignored) {
            return null;
        }
    }

    private Tournament currentTournament(UUID userId, Role role) {
        Tournament tournament = role == Role.DIRECTOR ? current.getByTd(userId) : current.getByPlayerId(userId);
        checkSupportsTeams(tournament);
        if (role == Role.DIRECTOR) {
            tournament.checkDirector(userId);
        }
        return tournament;
    }

    private Tournament lockCurrentTournament(UUID userId, Role role, UUID expectedId) {
        Tournament tournament = TournamentMapper.fromDto(current.getTournamentRepository().getByIdForUpdate(expectedId));
        Optional<UUID> selectedId = role == Role.DIRECTOR ? current.getCurrentTournamentRepository().getTournamentIdByTd(userId)
                : current.getCurrentTournamentRepository().getTournamentIdByPlayer(userId);
        checkSelection(expectedId, selectedId.orElse(null));
        checkSupportsTeams(tournament);
        if (role == Role.DIRECTOR) {
            tournament.checkDirector(userId);
        }
        return tournament;
    }

    private void checkSelection(UUID expected, UUID selected) {
        if (!expected.equals(selected)) {
            throw new TournamentSelectionChangedException(expected, selected);
        }
    }

    private void checkRegistrationAvailable(Tournament tournament, Role role) {
        if (role == Role.PLAYER) {
            checkTeamRosterCanChange(tournament);
            tournament.checkParticipantsCanBeChanged();
        }
    }

    private void checkTeamRosterCanChange(Tournament tournament) {
        if (tournament.isTeamMovement()) {
            throw new DomainValidationException("Игроки не могут менять состав команд после планирования командного движения.");
        }
    }

    private boolean supportsTeams(Tournament tournament) {
        return supportsTeams(tournament.getUuid(), tournament.isTeamMovement());
    }

    private boolean supportsTeams(UUID tournamentId, boolean teamMovement) {
        return teamMovement || teamsEnabled(tournamentId);
    }

    private boolean teamsEnabled(UUID tournamentId) {
        return settings.find(tournamentId, TournamentSettings.TEAMS_ENABLED).orElse(TournamentSettings.TEAMS_ENABLED.defaultValue());
    }

    private void checkSupportsTeams(Tournament tournament) {
        if (!supportsTeams(tournament)) {
            throw new TournamentModeException(tournament.getUuid(), TournamentModeException.Requirement.TEAMS_ENABLED);
        }
    }

    private List<PairDto> participants(UUID tournamentId) {
        return pairs.filterByIds(current.getTournamentRepository().getAllPairs(tournamentId));
    }

    private PairDto pairOf(List<PairDto> participants, UUID tournamentId, UUID userId) {
        return participants.stream().filter(pair -> containsPlayer(pair, userId)).findFirst()
                .orElseThrow(() -> new TournamentParticipationException(tournamentId, TournamentParticipationException.Reason.PAIR_REQUIRED));
    }

    private boolean containsPlayer(PairDto pair, UUID userId) {
        return pair.firstPlayer().id().equals(userId) || pair.secondPlayer().id().equals(userId);
    }

    private List<TournamentTeamDto> tournamentTeams(UUID tournamentId) {
        List<Team> selected = teams.findByTournamentId(tournamentId);
        List<UUID> pairIds = selected.stream().flatMap(team -> Stream.of(team.firstPairId(), team.secondPairId()))
                .distinct().toList();
        Map<UUID, PairDto> byId = byId(pairs.filterByIds(pairIds));
        return selected.stream().map(team -> toDto(team, byId)).toList();
    }

    private TournamentTeamDto removeTeam(UUID tournamentId, Team team) {
        TournamentTeamDto removed = toDto(team, byId(pairs.filterByIds(List.of(team.firstPairId(), team.secondPairId()))));
        teams.delete(tournamentId, List.of(team.id()));
        return removed;
    }

    private Map<UUID, PairDto> byId(List<PairDto> participants) {
        return participants.stream().collect(Collectors.toMap(PairDto::id, Function.identity()));
    }

    private TournamentTeamDto toDto(Team team, Map<UUID, PairDto> participants) {
        return new TournamentTeamDto(team.id(), team.name(), participants.get(team.firstPairId()), participants.get(team.secondPairId()));
    }

    private String requireName(String name) {
        String title = Objects.requireNonNullElse(name, "").strip();
        if (title.isBlank() || title.codePointCount(0, title.length()) > 100 || title.codePoints().anyMatch(Character::isISOControl)) {
            throw new DomainValidationException("Введите название команды одной строкой, от 1 до 100 символов.");
        }
        return title;
    }
}
