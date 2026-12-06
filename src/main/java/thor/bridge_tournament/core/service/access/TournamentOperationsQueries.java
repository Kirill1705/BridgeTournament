package thor.bridge_tournament.core.service.access;

import lombok.RequiredArgsConstructor;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.tournament.MovementType;
import thor.bridge_tournament.core.domain.settings.TournamentSettings;
import thor.bridge_tournament.core.domain.settings.UserSetting;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.domain.tournament.TournamentNode;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.exception.BoardNotFoundException;
import thor.bridge_tournament.core.exception.DomainException;
import thor.bridge_tournament.core.exception.ResourceNotFoundException;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.mapping.TournamentMapper;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.tournament.CurrentTournamentsDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentPlayers;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;
import thor.bridge_tournament.core.port.input.BoardProtocolService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.output.repository.BoardEntryRepository;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;
import thor.bridge_tournament.core.port.output.repository.MovementRepository;
import thor.bridge_tournament.core.port.output.repository.PairRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentNodeRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentSettingsRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentTeamRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentTeamRepository.Team;
import thor.bridge_tournament.core.service.access.TournamentOperationsAccess.Role;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Stream;

@RequiredArgsConstructor
public class TournamentOperationsQueries {
    private final TournamentOperationsAccess access;
    private final CurrentTournamentManager current;
    private final TournamentService tournaments;
    private final PairRepository pairs;
    private final TournamentTeamRepository teams;
    private final TournamentSettingsRepository settings;
    private final BoardRepository boards;
    private final BoardEntryRepository entries;
    private final TournamentNodeRepository nodes;
    private final MovementRepository movements;
    private final BoardProtocolService protocols;

    public MyContext myContext(UUID actor) {
        CurrentTournamentsDto selected = tournaments.getCurrentTournaments(actor);
        TournamentDto player = selected.playerTournament() == null ? null : selected.playerTournament().tournament();
        TournamentDto director = selected.directorTournament() == null ? null : selected.directorTournament().tournament();
        PairDto pair = player == null ? null : playerPair(actor, player.id()).orElse(null);
        Team team = pair == null ? null : teams.findByTournamentId(player.id()).stream()
                .filter(candidate -> candidate.contains(pair.id())).findFirst().orElse(null);
        return new MyContext(current.getUserRepository().getById(actor), player, director, pair, team);
    }

    public List<TournamentDto> registrationTournaments() {
        return tournaments.getRecentTournaments().stream().map(summary -> current.getTournamentRepository().getById(summary.id()))
                .toList();
    }

    public TournamentPlayers roster(UUID actor, UUID tournamentId) {
        access.require(actor, tournamentId, Role.PARTICIPANT);
        if (access.directs(actor, tournamentId)) return tournaments.getAllPlayers(actor, tournamentId);
        List<PairDto> own = playerPair(actor, tournamentId).stream().toList();
        return new TournamentPlayers(own.isEmpty() ? List.of(current.getUserRepository().getById(actor)) : List.of(),
                own, tournamentId);
    }

    public List<UserDto> directors(UUID actor, UUID tournamentId) {
        Tournament tournament = access.require(actor, tournamentId, Role.PARTICIPANT);
        return current.getUserRepository().filterByIds(tournament.getTds());
    }

    public List<Team> teams(UUID actor, UUID tournamentId) {
        access.require(actor, tournamentId, Role.PARTICIPANT);
        return access.directs(actor, tournamentId) ? teams.findByTournamentId(tournamentId)
                : playerPair(actor, tournamentId).stream().flatMap(pair -> teams.findByTournamentId(tournamentId).stream()
                        .filter(team -> team.contains(pair.id()))).toList();
    }

    public List<PairDto> pairs(UUID tournamentId) {
        return pairs.filterByIds(current.getTournamentRepository().getAllPairs(tournamentId));
    }

    public PairDto pair(UUID tournamentId, UUID pairId) {
        return pairs(tournamentId).stream().filter(pair -> pair.id().equals(pairId)).findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Пара не найдена в этом турнире."));
    }

    public Optional<PairDto> playerPair(UUID actor, UUID tournamentId) {
        return pairs(tournamentId).stream().filter(pair -> includes(pair, actor)).findFirst();
    }

    public TournamentContext context(UUID actor, UUID tournamentId) {
        Tournament tournament = access.require(actor, tournamentId, Role.PARTICIPANT);
        boolean director = access.directs(actor, tournamentId);
        Map<String, Object> values = Map.of(
                "teams_enabled", tournamentSetting(tournamentId, TournamentSettings.TEAMS_ENABLED),
                "imp_trim_percent", tournamentSetting(tournamentId, TournamentSettings.IMP_TRIM) * 100);
        boolean paired = playerPair(actor, tournamentId).isPresent();
        List<String> actions = new ArrayList<>();
        if (tournament.resultsAvailable(actor)) actions.add("get_pair_results");
        if (director) {
            actions.add("list_tournament_events");
            switch (tournament.getStatus()) {
                case CREATED -> actions.add("start_tournament");
                case STARTED -> actions.add("publish_preliminary_results");
                case PRELIMINARY_RESULTS -> actions.add("finish_tournament");
                case FINISHED -> actions.add("save_director_result");
            }
        }
        if (paired && (tournament.getStatus() == TournamentStatus.STARTED
                || tournament.getStatus() == TournamentStatus.PRELIMINARY_RESULTS)) actions.add("submit_my_tournament_result");
        return new TournamentContext(TournamentMapper.toDto(tournament), director,
                paired, tournament.resultsAvailable(actor), values, List.copyOf(actions));
    }

    private <T> T tournamentSetting(UUID tournamentId, UserSetting<T> setting) {
        return settings.find(tournamentId, setting).orElseGet(setting::defaultValue);
    }

    public Readiness readiness(UUID actor, UUID tournamentId, String transition, boolean teamMovement) {
        Tournament tournament = access.require(actor, tournamentId, Role.DIRECTOR);
        List<String> warnings = new ArrayList<>();
        List<DomainException> blockers = new ArrayList<>();
        TournamentPlayers roster = tournaments.getAllPlayers(actor, tournamentId);
        Object template = null;
        try {
            switch (transition) {
                case "start" -> {
                    if (teamMovement) {
                        tournament.startTeamMovement();
                        int count = teams.findByTournamentId(tournamentId).size();
                        if (count < 2) throw new thor.bridge_tournament.core.exception.DomainValidationException("Нужны минимум две команды.");
                        Integer rounds = tournament.getRounds();
                        if (rounds == null || rounds > tournament.getBoards()) {
                            throw new thor.bridge_tournament.core.exception.DomainValidationException("Укажите допустимое число туров.");
                        }
                        int slots = 2 * (count + count % 2);
                        template = movements.find(MovementType.TEAM_ROUND_ROBIN, slots, List.of(rounds))
                                .orElseThrow(() -> new thor.bridge_tournament.core.exception.MovementNotFoundException(slots));
                        warnings.add("Сыграют пары зарегистрированных команд.");
                    } else {
                        tournament.start();
                        if (tournament.isWithMovement()) {
                            int count = roster.pairs().size();
                            if (count < 2) throw new thor.bridge_tournament.core.exception.DomainValidationException("Нужны минимум две пары.");
                            int slots = count + count % 2;
                            template = movements.find(MovementType.HOWELL, slots, tournament.getPossibleRoundsQuantity())
                                    .orElseThrow(() -> new thor.bridge_tournament.core.exception.MovementNotFoundException(slots));
                            if (!roster.playersWithOutPair().isEmpty()) warnings.add("Игроки без пары будут сняты с турнира.");
                        }
                    }
                }
                case "publish_preliminary" -> tournament.setPreliminaryResultsStatus();
                case "finish" -> tournament.finish();
                default -> throw new IllegalArgumentException("Invalid transition");
            }
        } catch (DomainException validation) {
            blockers.add(validation);
        }
        if (!"start".equals(transition) && !allDrafts(tournamentId).isEmpty()) {
            warnings.add("Есть результаты, которые ожидают подтверждения.");
        }
        return new Readiness(blockers, warnings, template, roster);
    }

    public List<BoardStatus> boardStatuses(UUID actor, UUID tournamentId) {
        Tournament tournament = access.require(actor, tournamentId, Role.PARTICIPANT);
        boolean director = access.directs(actor, tournamentId);
        Set<Integer> numbers = new TreeSet<>();
        if (director) {
            boards.getBoardsForTournament(tournamentId).forEach(board -> numbers.add(board.number()));
        } else if (tournament.isWithMovement()) {
            nodes.getAllMovementsForPlayer(actor, tournamentId).forEach(node -> numbers.addAll(node.boards()));
        }
        List<BoardEntryDto> approved = entries.findByTournamentId(tournamentId).stream()
                .filter(entry -> director || includes(entry.ns(), actor) || includes(entry.ew(), actor)).toList();
        List<BoardEntryDto> drafts = (director ? allDrafts(tournamentId) : entries.findDraftsForPlayer(tournamentId, actor)).stream()
                .filter(entry -> director || includes(entry.ns(), actor) || includes(entry.ew(), actor)).toList();
        Stream.concat(approved.stream(), drafts.stream()).forEach(entry -> numbers.add(entry.board().number()));
        return numbers.stream().map(number -> new BoardStatus(number,
                approved.stream().filter(entry -> entry.board().number() == number).count(),
                drafts.stream().filter(entry -> entry.board().number() == number).count())).toList();
    }

    public List<ScheduledMeeting> meetingsForDirector(UUID actor, UUID id, int number, UUID pair) {
        Tournament tournament = access.require(actor, id, Role.DIRECTOR);
        tournament.checkHasStarted();
        Optional<Integer> board = boards.findIdByTournament(id, number);
        List<TournamentNode> appointments = tournament.getStatus() == TournamentStatus.FINISHED
                ? nodes.findRecordedMeetings(id, number) : nodes.findByBoardNumber(id, number);
        return appointments.stream().filter(node -> pair == null || node.ns().id().equals(pair) || node.ew().id().equals(pair))
                .map(node -> {
                    BoardEntryDto saved = board.flatMap(boardId -> entries.findByMeeting(node.id(), boardId)).orElse(null);
                    return new ScheduledMeeting(node.id(), node.round(), node.table(), node.ns(), node.ew(),
                            saved == null ? null : saved.revision());
                }).toList();
    }

    public List<PendingEntry> confirmations(UUID actor, UUID tournamentId, String scope) {
        access.require(actor, tournamentId, "tournament".equals(scope) ? Role.DIRECTOR : Role.PARTICIPANT);
        List<BoardEntryDto> submitted = "tournament".equals(scope) ? allDrafts(tournamentId)
                : entries.findDraftsForPlayer(tournamentId, actor);
        return submitted.stream().filter(entry -> switch (scope) {
                    case "mine_to_confirm" -> includes(confirmingPair(entry), actor);
                    case "mine_submitted" -> entry.writer().id().equals(actor);
                    default -> true;
                })
                .map(entry -> new PendingEntry(entry.id(), entry.board().number(), entry.revision(), entry.writer(), confirmingPair(entry)))
                .sorted(Comparator.comparingInt(PendingEntry::boardNumber).thenComparing(PendingEntry::entryId)).toList();
    }

    private List<BoardEntryDto> allDrafts(UUID tournamentId) {
        return entries.findDraftsByTournamentId(tournamentId);
    }

    public boolean teamPairsPlayedDifferentOpponents(UUID actor, UUID tournamentId, int number, UUID teamId, UUID opponentId) {
        Tournament tournament = access.require(actor, tournamentId, Role.PARTICIPANT);
        tournament.checkResultsAvailable(actor);
        List<Team> registered = teams.findByTournamentId(tournamentId);
        Map<UUID, UUID> teamsByPair = new HashMap<>();
        for (Team team : registered) {
            teamsByPair.put(team.firstPairId(), team.id());
            teamsByPair.put(team.secondPairId(), team.id());
        }
        Map<UUID, Set<UUID>> opponents = new HashMap<>();
        for (BoardEntryDto entry : entries.findByTournamentId(tournamentId)) {
            if (entry.board().number() != number || entry.ns() == null || entry.ew() == null) continue;
            recordOpponent(opponents, teamsByPair, entry.ns().id(), entry.ew().id());
            recordOpponent(opponents, teamsByPair, entry.ew().id(), entry.ns().id());
        }
        return registered.stream().filter(team -> teamId == null || team.id().equals(teamId)).anyMatch(team -> {
            Set<UUID> first = opponents.getOrDefault(team.firstPairId(), Set.of());
            Set<UUID> second = opponents.getOrDefault(team.secondPairId(), Set.of());
            if (first.isEmpty() || second.isEmpty()) return false;
            if (opponentId != null) return first.contains(opponentId) != second.contains(opponentId);
            return first.stream().noneMatch(second::contains);
        });
    }

    private static void recordOpponent(Map<UUID, Set<UUID>> opponents, Map<UUID, UUID> teams, UUID pair, UUID opponent) {
        opponents.computeIfAbsent(pair, ignored -> new LinkedHashSet<>()).add(teams.getOrDefault(opponent, opponent));
    }

    private static PairDto confirmingPair(BoardEntryDto draft) {
        return includes(draft.ns(), draft.writer().id()) ? draft.ew() : draft.ns();
    }

    public TournamentProtocolDto protocol(UUID actor, BoardReference ref) {
        if (ref.tournamentId() != null) {
            access.require(actor, ref.tournamentId(), Role.PARTICIPANT);
            int id = ref.boardId() != null ? ref.boardId() : boards.findIdByTournament(ref.tournamentId(), ref.boardNumber())
                    .orElseThrow(() -> new BoardNotFoundException(ref.boardNumber()));
            return protocols.getById(actor, id, ref.tournamentId());
        }
        List<UUID> linked = boards.getTournamentIds(ref.boardId());
        if (linked.isEmpty()) return protocols.getById(actor, ref.boardId());
        CurrentTournamentsDto selected = tournaments.getCurrentTournaments(actor);
        UUID tournamentId = Stream.of(selected.playerTournament(), selected.directorTournament()).filter(Objects::nonNull)
                .map(detail -> detail.tournament().id()).filter(linked::contains).findFirst().orElseThrow(() ->
                        new TournamentAccessException(linked.getFirst(), TournamentAccessException.Reason.PARTICIPANT_REQUIRED));
        return protocols.getById(actor, ref.boardId(), tournamentId);
    }

    public static boolean includes(PairDto pair, UUID actor) {
        return pair != null && (pair.firstPlayer().id().equals(actor) || pair.secondPlayer().id().equals(actor));
    }

    public record BoardReference(UUID tournamentId, Integer boardNumber, Integer boardId) {}
    public record MyContext(UserDto profile, TournamentDto player, TournamentDto director, PairDto pair, Team team) {}
    public record TournamentContext(TournamentDto tournament, boolean director, boolean paired,
                                    boolean resultsAvailable, Map<String, Object> settings, List<String> availableActions) {}
    public record Readiness(List<DomainException> blockers, List<String> warnings, Object template, TournamentPlayers roster) {}
    public record BoardStatus(int number, long approved, long pending) {}
    public record PendingEntry(UUID entryId, int boardNumber, int revision, UserDto submittedBy, PairDto confirmers) {}
    public record ScheduledMeeting(UUID meeting_id, int round, int table, PairDto ns, PairDto ew, Integer revision) {}
}
