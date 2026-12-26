package thor.bridge_tournament.core.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.board.Board;
import thor.bridge_tournament.core.domain.movement.AverageBoardSelector;
import thor.bridge_tournament.core.domain.movement.Movement;
import thor.bridge_tournament.core.domain.movement.ScheduledBoard;
import thor.bridge_tournament.core.domain.movement.ScheduledBoard.Placement;
import thor.bridge_tournament.core.domain.tournament.MovementType;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.domain.tournament.TournamentNode;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.exception.DomainConflictException;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.InvalidBoardNumberException;
import thor.bridge_tournament.core.exception.TournamentSelectionChangedException;
import thor.bridge_tournament.core.exception.TournamentNotFoundException;
import thor.bridge_tournament.core.mapping.BoardMapper;
import thor.bridge_tournament.core.mapping.MovementMapper;
import thor.bridge_tournament.core.mapping.TournamentMapper;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.movement.MovementTemplateDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentChoiceDto;
import thor.bridge_tournament.core.port.input.TournamentScheduleService;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.BoardEntryRepository;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;
import thor.bridge_tournament.core.port.output.repository.MovementRepository;
import thor.bridge_tournament.core.port.output.repository.PairRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentNodeRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentTeamRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentTeamRepository.Team;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

@RequiredArgsConstructor
@Slf4j
public class TournamentScheduleServiceImpl implements TournamentScheduleService {
    private final CurrentTournamentManager current;
    private final TournamentNodeRepository nodes;
    private final BoardRepository boards;
    private final BoardEntryRepository entries;
    private final MovementRepository movements;
    private final PairRepository pairs;
    private final TournamentTeamRepository teams;
    private final TransactionalManager transactions;

    @Override
    public Schedule schedule(UUID directorId) {
        Tournament tournament = current.getByTd(directorId);
        tournament.checkDirector(directorId);
        return readSchedule(tournament);
    }

    @Override
    public List<TournamentChoiceDto> viewChoices(UUID userId) {
        return current.getChoices(userId);
    }

    @Override
    public MeetingSelection meetingSelection(UUID userId, UUID tournamentId) {
        UUID selectedId = tournamentId == null ? current.target().getTournamentIdByPlayer(userId)
                .or(() -> current.target().getTournamentIdByTd(userId))
                .orElseThrow(() -> new TournamentNotFoundException(userId)) : tournamentId;
        Tournament tournament = current.getSelected(userId, selectedId, false);
        return new MeetingSelection(selectedId, readSchedule(tournament).knownPairs());
    }

    @Override
    public List<ScheduledMeeting> findMeetings(UUID userId, UUID tournamentId, PairDto ns, PairDto ew) {
        current.getSelected(userId, tournamentId, false);
        record Seat(int round, int table) {}
        Map<Seat, Set<Integer>> meetings = new LinkedHashMap<>();
        for (ScheduledBoard row : nodes.getSchedule(tournamentId)) {
            Placement slot = row.placement();
            if (slot.round() > 0 && slot.ns().equals(ns.id()) && slot.ew().equals(ew.id())) {
                meetings.computeIfAbsent(new Seat(slot.round(), slot.table() + 1), ignored -> new java.util.TreeSet<>()).add(slot.board());
            }
        }
        return meetings.entrySet().stream().map(entry -> new ScheduledMeeting(entry.getKey().round(), entry.getKey().table(),
                List.copyOf(entry.getValue()))).toList();
    }

    private Schedule readSchedule(Tournament tournament) {
        UUID id = tournament.getUuid();
        List<ScheduledBoard> schedule = nodes.getSchedule(id);
        Set<UUID> currentPairs = new HashSet<>(current.getTournamentRepository().getAllPairs(id));
        Set<UUID> pairIds = new HashSet<>(currentPairs);
        for (ScheduledBoard row : schedule) {
            pairIds.add(row.placement().ns());
            pairIds.add(row.placement().ew());
        }
        List<PairDto> known = pairs.filterByIds(List.copyOf(pairIds));
        return new Schedule(id, tournament.getName(), known.stream().filter(pair -> currentPairs.contains(pair.id())).toList(), known, schedule);
    }

    @Override
    public List<TemplateOption> templates(UUID directorId, UUID tournamentId, int boardCount) {
        Tournament tournament = directorTournament(directorId, tournamentId, false);
        List<MovementTemplateDto> templates = catalog(tournament, boardCount);
        Map<UUID, UserDto> authors = current.getUserRepository().filterByIds(
                templates.stream().map(MovementTemplateDto::authorId).filter(java.util.Objects::nonNull).distinct().toList())
                .stream().collect(Collectors.toMap(UserDto::id, Function.identity()));
        return templates.stream().map(template -> option(template, authors)).toList();
    }

    @Override
    public Edit planTemplate(UUID directorId, UUID tournamentId, int boardCount, UUID templateId) {
        Tournament tournament = directorTournament(directorId, tournamentId, false);
        MovementTemplateDto template = catalog(tournament, boardCount).stream()
                .filter(candidate -> candidate.id().equals(templateId)).findFirst()
                .orElseThrow(() -> new DomainConflictException("Шаблон больше не подходит составу турнира. Выберите движение заново."));
        Movement movement = MovementMapper.fromDto(template.movement());
        List<PairDto> participants = participants(tournamentId);
        boolean team = movement.getType() == MovementType.TEAM_ROUND_ROBIN;
        List<PairDto> playing = team ? teamPairs(tournamentId, participants) : participants;
        List<Integer> numbers = IntStream.rangeClosed(1, boardCount).boxed().toList();
        List<TournamentNode> meetings = movement.scheduleTournament(
                new AverageBoardSelector(numbers, movement.getBoardSetCount()), playing, tournamentId);
        List<Placement> placements = new ArrayList<>();
        for (TournamentNode meeting : meetings) {
            for (int board : meeting.boards()) {
                placements.add(new Placement(board, meeting.round(), meeting.table(), meeting.ns().id(), meeting.ew().id(), team));
            }
        }
        return preview(tournamentId, nodes.getSchedule(tournamentId), placements, playing, templateId);
    }

    @Override
    public Edit planMeeting(UUID directorId, UUID tournamentId, int boardNumber, UUID ns, UUID ew, int table, Integer round) {
        directorTournament(directorId, tournamentId, false);
        checkBoardNumber(boardNumber);
        if (table <= 0 || round != null && round <= 0) {
            throw new DomainValidationException("Номера стола и тура должны быть положительными.");
        }
        if (ns.equals(ew)) throw new DomainValidationException("Выберите две разные пары.");
        checkParticipants(tournamentId, Set.of(ns, ew));
        List<PairDto> selected = pairs.filterByIds(List.of(ns, ew));
        Map<UUID, PairDto> selectedById = selected.stream().collect(Collectors.toMap(PairDto::id, Function.identity()));
        Set<UUID> players = players(selectedById, ns, ew);
        List<ScheduledBoard> before = nodes.getSchedule(tournamentId);
        if (before.stream().filter(ScheduledBoard::played).anyMatch(board -> board.placement().board() == boardNumber
                && board.players().stream().anyMatch(players::contains))) {
            throw new DomainValidationException("Одна из пар уже сыграла эту сдачу.");
        }
        Placement requested = new Placement(boardNumber, round == null ? 1 : round, table - 1, ns, ew, false);
        if (round == null) {
            int availableRound = firstAvailableRound(requested, before, players);
            requested = new Placement(boardNumber, availableRound, table - 1, ns, ew, false);
        }
        Placement resolved = requested;
        List<Placement> meeting = before.stream().map(ScheduledBoard::placement)
                .filter(existing -> Meeting.of(existing).sameSeats(resolved)).toList();
        boolean team = meeting.stream().filter(existing -> existing.board() == boardNumber).findFirst()
                .map(Placement::team).orElseGet(() -> meeting.stream().anyMatch(Placement::team));
        Placement placement = new Placement(boardNumber, resolved.round(), resolved.table(), ns, ew, team);
        log.info("schedule_meeting_planned tournament_id={} actor_id={} board={} table={} requested_round={} selected_round={} ns_pair_id={} ew_pair_id={}",
                tournamentId, directorId, boardNumber, table, round, placement.round(), ns, ew);
        return preview(tournamentId, before, List.of(placement), selected, null);
    }

    @Override
    public Edit removeSchedule(UUID directorId, UUID tournamentId) {
        directorTournament(directorId, tournamentId, false);
        List<ScheduledBoard> before = nodes.getSchedule(tournamentId);
        List<ScheduledBoard> removals = before.stream().filter(this::canRemove).toList();
        return new Edit(tournamentId, before, List.of(), removals, removals, 0, false, null);
    }

    @Override
    public Edit removeMeeting(UUID directorId, UUID tournamentId, int board, UUID ns, UUID ew) {
        directorTournament(directorId, tournamentId, false);
        List<ScheduledBoard> before = nodes.getSchedule(tournamentId);
        List<ScheduledBoard> removals = before.stream().filter(this::canRemove)
                .filter(candidate -> candidate.placement().board() == board && candidate.placement().ns().equals(ns)
                        && candidate.placement().ew().equals(ew)).toList();
        if (removals.isEmpty()) throw new DomainConflictException("Эта встреча уже сыграна или убрана из расписания.");
        return new Edit(tournamentId, before, List.of(), removals, removals, 0, false, null);
    }

    @Override
    public void apply(UUID directorId, Edit edit, boolean clearAll) {
        transactions.executeTransactional(() -> {
            directorTournament(directorId, edit.tournamentId(), true);
            if (!nodes.getSchedule(edit.tournamentId()).equals(edit.before())) {
                throw new DomainConflictException("Расписание или результаты изменились. Откройте управление движением заново.");
            }
            Set<UUID> playing = new HashSet<>();
            for (Placement slot : edit.additions()) {
                playing.add(slot.ns());
                playing.add(slot.ew());
            }
            if (!playing.isEmpty()) checkParticipants(edit.tournamentId(), playing);
            List<ScheduledBoard> removals = clearAll ? edit.allRemovals() : edit.conflicts();
            for (ScheduledBoard removed : removals) {
                if (!canRemove(removed)) throw new DomainConflictException("Сыгранную встречу нельзя удалить из расписания.");
                if (removed.draft()) entries.softDelete(removed.entryId());
                nodes.removeBoard(removed.meetingId(), removed.placement().board());
            }
            Set<ScheduledBoard> removedBoards = Set.copyOf(removals);
            List<ScheduledBoard> remaining = edit.before().stream().filter(board -> !removedBoards.contains(board)).toList();
            savePlacements(directorId, edit.tournamentId(), edit.additions(), remaining);
            transactions.afterCommit(() -> {
                log.info("schedule_applied tournament_id={} actor_id={} template_id={} added={} removed={} skipped={} clear_all={} repeated_opponents={}",
                        edit.tournamentId(), directorId, edit.templateId(), edit.additions().size(), removals.size(), edit.skipped(),
                        clearAll, edit.repeatedOpponents());
                for (ScheduledBoard removed : removals) {
                    log.info("schedule_board_removed tournament_id={} actor_id={} meeting_id={} placement={} draft_entry_id={}",
                            edit.tournamentId(), directorId, removed.meetingId(), removed.placement(), removed.entryId());
                }
            });
        });
    }

    @Override
    public PairSwap planPairSwap(UUID directorId, UUID tournamentId, UUID first, UUID second) {
        Tournament tournament = directorTournament(directorId, tournamentId, false);
        PairSwap plan = pairSwap(readSchedule(tournament), first, second);
        log.info("schedule_pair_swap_planned tournament_id={} actor_id={} first_pair_id={} second_pair_id={} changed={} preserved={} warnings={}",
                tournamentId, directorId, first, second, plan.after().size(), plan.unchanged(), plan.warnings());
        return plan;
    }

    private PairSwap pairSwap(Schedule schedule, UUID first, UUID second) {
        if (first.equals(second)) throw new DomainValidationException("Выберите две разные пары.");
        Map<UUID, PairDto> registered = schedule.pairs().stream().collect(Collectors.toMap(PairDto::id, Function.identity()));
        if (!registered.containsKey(first) || !registered.containsKey(second)) {
            throw new DomainConflictException("Обе пары должны участвовать в этом турнире. Обновите список пар.");
        }
        List<ScheduledBoard> before = new ArrayList<>();
        List<Placement> after = new ArrayList<>();
        Set<UUID> selectedPlayers = players(registered, first, second);
        List<ScheduledBoard> fixed = new ArrayList<>();
        int unchanged = 0;
        for (ScheduledBoard row : schedule.boards()) {
            Placement slot = row.placement();
            boolean selected = slot.hasPair(first) || slot.hasPair(second);
            if (!selected || slot.round() == 0 || row.entryId() != null) {
                // A former partnership can still have a result for one of the selected players.
                if (row.players().stream().anyMatch(selectedPlayers::contains)) fixed.add(row);
                if (selected) unchanged++;
                continue;
            }
            before.add(row);
            after.add(new Placement(slot.board(), slot.round(), slot.table(), exchange(slot.ns(), first, second),
                    exchange(slot.ew(), first, second), slot.team()));
        }
        if (after.isEmpty()) throw new DomainConflictException("У выбранных пар нет назначений без результата или черновика.");

        List<String> warnings = swapWarnings(fixed, after, registered, first, second);
        if (after.stream().anyMatch(Placement::team) && teams.findByTournamentId(schedule.tournamentId()).stream()
                .noneMatch(team -> team.contains(first) && team.contains(second))) {
            warnings.add("Обмен может нарушить командное движение. Проверьте ответные столы и состав соперников.");
        }
        return new PairSwap(schedule.tournamentId(), registered.get(first), registered.get(second),
                List.copyOf(before), List.copyOf(after), unchanged, List.copyOf(warnings));
    }

    private UUID exchange(UUID pair, UUID first, UUID second) {
        if (pair.equals(first)) return second;
        return pair.equals(second) ? first : pair;
    }

    private List<String> swapWarnings(List<ScheduledBoard> fixed, List<Placement> after,
                                      Map<UUID, PairDto> registered, UUID first, UUID second) {
        Set<Integer> splitRounds = new TreeSet<>();
        boolean repeated = false;
        for (Placement slot : after) {
            // The moving assignments are a permutation. Only the seats that stay put can conflict with them.
            if (slot.hasPairs(first, second)) continue;
            PairDto incoming = registered.get(slot.hasPair(first) ? first : second);
            for (ScheduledBoard other : fixed) {
                Placement previous = other.placement();
                if (previous.round() > 0 && previous.round() != slot.round() && previous.hasPairs(slot.ns(), slot.ew())) {
                    repeated = true;
                }
                if (!other.players().contains(incoming.firstPlayer().id())
                        && !other.players().contains(incoming.secondPlayer().id())) continue;
                if (previous.board() == slot.board()) {
                    log.warn("schedule_pair_swap_conflict first_pair_id={} second_pair_id={} incoming_pair_id={} board={} meeting_id={} entry_id={} status={}",
                            first, second, incoming.id(), slot.board(), other.meetingId(), other.entryId(), other.status());
                    String reason = other.played() ? "Уже есть результат." : other.draft() ? "Уже есть черновик." : "Уже есть назначение.";
                    throw new DomainConflictException("Обмен невозможен. Игрок пары " + incoming.firstPlayer().surname()
                            + " — " + incoming.secondPlayer().surname() + " получит сдачу № " + slot.board() + " дважды. " + reason);
                }
                if (previous.round() == slot.round() && previous.table() != slot.table()) splitRounds.add(slot.round());
            }
        }
        List<String> warnings = new ArrayList<>();
        if (!splitRounds.isEmpty()) {
            String rounds = splitRounds.stream().map(Object::toString).collect(Collectors.joining(", "));
            warnings.add("После обмена придётся сменить стол в пределах тура. Затронутые туры — " + rounds + ".");
        }
        if (repeated) warnings.add("Некоторые соперники встретятся повторно.");
        return warnings;
    }

    @Override
    public void swapPairs(UUID directorId, PairSwap swap) {
        transactions.executeTransactional(() -> {
            Tournament tournament = directorTournament(directorId, swap.tournamentId(), true);
            Schedule schedule = readSchedule(tournament);
            PairSwap actual = pairSwap(schedule, swap.first().id(), swap.second().id());
            if (!actual.equals(swap)) {
                log.warn("schedule_pair_swap_stale tournament_id={} actor_id={} first_pair_id={} second_pair_id={} expected={} actual={}",
                        swap.tournamentId(), directorId, swap.first().id(), swap.second().id(), swap.after().size(), actual.after().size());
                throw new DomainConflictException("Расписание или результаты изменились. Проверьте обмен заново.");
            }
            Set<ScheduledBoard> moving = Set.copyOf(actual.before());
            List<ScheduledBoard> fixed = schedule.boards().stream().filter(row -> !moving.contains(row)).toList();
            nodes.removeUnplayedBoardsForPair(actual.tournamentId(), actual.first().id());
            nodes.removeUnplayedBoardsForPair(actual.tournamentId(), actual.second().id());
            savePlacements(directorId, actual.tournamentId(), actual.after(), fixed);
            if (actual.before().stream().anyMatch(ScheduledBoard::withdrawn)) {
                Map<Meeting, UUID> targets = existingMeetings(nodes.getSchedule(actual.tournamentId()));
                for (int index = 0; index < actual.before().size(); index++) {
                    if (actual.before().get(index).withdrawn()) {
                        Placement slot = actual.after().get(index);
                        nodes.withdrawBoard(targets.get(Meeting.of(slot)), slot.board());
                    }
                }
            }
            transactions.afterCommit(() -> log.info(
                    "schedule_pairs_swapped tournament_id={} actor_id={} first_pair_id={} second_pair_id={} changed={} preserved={} warnings={}",
                    actual.tournamentId(), directorId, actual.first().id(), actual.second().id(), actual.after().size(),
                    actual.unchanged(), actual.warnings()));
        });
    }

    @Override
    public AxisChange findAxes(UUID directorId, UUID tournamentId, int board, UUID first, UUID second) {
        directorTournament(directorId, tournamentId, false);
        return axes(tournamentId, nodes.getSchedule(tournamentId), board, first, second);
    }

    @Override
    public void swapAxes(UUID directorId, AxisChange change) {
        transactions.executeTransactional(() -> {
            directorTournament(directorId, change.tournamentId(), true);
            List<ScheduledBoard> before = nodes.getSchedule(change.tournamentId());
            if (!axes(change.tournamentId(), before, change.board(), change.first(), change.second()).equals(change)) {
                throw new DomainConflictException("Назначение или утверждённый результат изменились. Проверьте оси заново.");
            }
            Map<UUID, PairDto> byId = pairs.filterByIds(List.of(change.first(), change.second())).stream()
                    .collect(Collectors.toMap(PairDto::id, Function.identity()));
            Map<Meeting, UUID> existing = existingMeetings(before);
            if (change.planned() != null) swap(directorId, change.tournamentId(), change.planned(), byId, existing);
            if (change.recorded() != null && !change.recorded().equals(change.planned())) {
                swap(directorId, change.tournamentId(), change.recorded(), byId, existing);
            }
        });
    }

    private AxisChange axes(UUID tournamentId, List<ScheduledBoard> schedule, int board, UUID first, UUID second) {
        checkBoardNumber(board);
        if (first.equals(second)) throw new DomainValidationException("Выберите две разные пары.");
        List<ScheduledBoard> matches = schedule.stream()
                .filter(candidate -> candidate.placement().board() == board && candidate.placement().hasPairs(first, second)).toList();
        if (matches.stream().anyMatch(ScheduledBoard::draft)) {
            throw new DomainValidationException("У этой встречи есть черновик. Сначала подтвердите или удалите его.");
        }
        ScheduledBoard planned = matches.stream().filter(candidate -> candidate.placement().round() > 0).findFirst().orElse(null);
        ScheduledBoard recorded = matches.stream().filter(ScheduledBoard::played).findFirst().orElse(null);
        return new AxisChange(tournamentId, board, first, second, planned, recorded);
    }

    private void swap(UUID directorId, UUID tournamentId, ScheduledBoard board, Map<UUID, PairDto> pairsById,
                      Map<Meeting, UUID> existing) {
        Placement original = board.placement();
        Meeting switched = new Meeting(original.round(), original.table(), original.ew(), original.ns(), original.team());
        UUID existingId = original.round() > 0 ? existing.get(switched) : null;
        UUID targetId;
        if (existingId == null) {
            targetId = nodes.saveNode(new TournamentNode(null, tournamentId, original.round(), original.table(),
                    List.of(original.board()), pairsById.get(original.ew()), pairsById.get(original.ns()), original.team())).id();
        } else {
            nodes.addBoards(existingId, List.of(original.board()));
            targetId = existingId;
        }
        if (board.played()) {
            entries.swapApprovedSides(board.entryId());
            nodes.moveEntry(board.entryId(), board.meetingId(), targetId);
        }
        if (board.withdrawn()) nodes.withdrawBoard(targetId, original.board());
        nodes.removeBoard(board.meetingId(), original.board());
        transactions.afterCommit(() -> log.info(
                "schedule_axes_swapped tournament_id={} actor_id={} placement_before={} from_meeting_id={} to_meeting_id={} entry_id={}",
                tournamentId, directorId, original, board.meetingId(), targetId, board.entryId()));
    }

    private Edit preview(UUID tournamentId, List<ScheduledBoard> before, List<Placement> proposals, List<PairDto> playing,
                         UUID templateId) {
        Set<Placement> unchanged = before.stream().map(ScheduledBoard::placement).collect(Collectors.toSet());
        Map<UUID, PairDto> byId = playing.stream().collect(Collectors.toMap(PairDto::id, Function.identity()));
        Map<Placement, Set<UUID>> candidates = new LinkedHashMap<>();
        for (Placement slot : proposals) {
            if (!unchanged.contains(slot)) candidates.put(slot, players(byId, slot.ns(), slot.ew()));
        }
        List<ScheduledBoard> protectedBoards = before.stream().filter(board -> !canRemove(board)).toList();
        List<Placement> additions = candidates.keySet().stream()
                .filter(slot -> protectedBoards.stream().noneMatch(board -> board.conflicts(slot, candidates.get(slot)))).toList();
        int skipped = candidates.size() - additions.size();
        Set<Placement> proposed = Set.copyOf(proposals);
        List<ScheduledBoard> removable = before.stream().filter(this::canRemove)
                .filter(board -> !proposed.contains(board.placement())).toList();
        Set<ScheduledBoard> conflicts = removable.stream()
                .filter(board -> additions.stream().anyMatch(slot -> board.conflicts(slot, candidates.get(slot))))
                .collect(Collectors.toSet());
        Map<Opponents, Integer> rounds = new java.util.HashMap<>();
        for (ScheduledBoard slot : before) {
            if (!conflicts.contains(slot) && slot.placement().round() > 0) {
                rounds.merge(Opponents.of(slot.placement()), slot.placement().round(), Math::min);
            }
        }
        boolean repeated = false;
        for (Placement slot : additions) {
            Integer previous = rounds.putIfAbsent(Opponents.of(slot), slot.round());
            if (previous != null && previous != slot.round()) repeated = true;
        }
        return new Edit(tournamentId, before, additions, removable.stream().filter(conflicts::contains).toList(), removable,
                skipped, repeated, templateId);
    }

    private Set<UUID> players(Map<UUID, PairDto> pairsById, UUID ns, UUID ew) {
        PairDto northSouth = pairsById.get(ns);
        PairDto eastWest = pairsById.get(ew);
        return Set.of(northSouth.firstPlayer().id(), northSouth.secondPlayer().id(),
                eastWest.firstPlayer().id(), eastWest.secondPlayer().id());
    }

    private int firstAvailableRound(Placement placement, List<ScheduledBoard> existing, Set<UUID> players) {
        Set<Integer> rounds = new TreeSet<>();
        Set<Integer> blocked = new HashSet<>();
        for (ScheduledBoard row : existing) {
            Placement assigned = row.placement();
            int round = assigned.round();
            Placement sameRound = new Placement(placement.board(), round, placement.table(), placement.ns(),
                    placement.ew(), placement.team());
            if (round > 0 && placement.board() == assigned.board() && Meeting.of(assigned).sameSeats(sameRound)) {
                return round;
            }
        }
        for (ScheduledBoard row : existing) {
            int round = row.placement().round();
            if (row.placement().board() == placement.board() && players.stream().anyMatch(row.players()::contains)) {
                throw new DomainConflictException("Эта сдача уже назначена одной из пар. Чтобы изменить назначение, укажите тур явно.");
            }
            if (round == 0) continue;
            rounds.add(round);
            Placement sameRound = new Placement(placement.board(), round, placement.table(), placement.ns(),
                    placement.ew(), placement.team());
            if (row.conflicts(sameRound, players)) blocked.add(round);
        }
        for (int round : rounds) {
            if (!blocked.contains(round)) return round;
        }
        int round = 1;
        while (rounds.contains(round)) round = Math.addExact(round, 1);
        return round;
    }

    private record Opponents(UUID first, UUID second) {
        private static Opponents of(Placement slot) {
            return slot.ns().compareTo(slot.ew()) < 0 ? new Opponents(slot.ns(), slot.ew()) : new Opponents(slot.ew(), slot.ns());
        }
    }

    private boolean canRemove(ScheduledBoard board) {
        return board.placement().round() > 0 && !board.played();
    }

    private record Meeting(int round, int table, UUID ns, UUID ew, boolean team) {
        private static Meeting of(Placement slot) {
            return new Meeting(slot.round(), slot.table(), slot.ns(), slot.ew(), slot.team());
        }

        private boolean sameSeats(Placement slot) {
            return round == slot.round() && table == slot.table() && ns.equals(slot.ns()) && ew.equals(slot.ew());
        }
    }

    private Map<Meeting, UUID> existingMeetings(List<ScheduledBoard> schedule) {
        Map<Meeting, UUID> meetingIds = new LinkedHashMap<>();
        for (ScheduledBoard board : schedule) {
            meetingIds.putIfAbsent(Meeting.of(board.placement()), board.meetingId());
        }
        return meetingIds;
    }

    private void savePlacements(UUID directorId, UUID tournamentId, List<Placement> additions, List<ScheduledBoard> remaining) {
        if (additions.isEmpty()) return;
        Set<Integer> existingBoards = boards.getBoardsForTournament(tournamentId).stream()
                .map(BoardDto::number).collect(Collectors.toSet());
        Map<Meeting, List<Integer>> grouped = new LinkedHashMap<>();
        Set<UUID> pairIds = new HashSet<>();
        for (Placement slot : additions) {
            if (existingBoards.add(slot.board())) {
                int id = boards.save(BoardMapper.toDto(new Board(slot.board())));
                boards.addBoardToTournament(id, tournamentId);
            }
            grouped.computeIfAbsent(Meeting.of(slot), ignored -> new ArrayList<>()).add(slot.board());
        }
        Map<Meeting, UUID> existing = existingMeetings(remaining);
        for (Map.Entry<Meeting, List<Integer>> group : grouped.entrySet()) {
            Meeting meeting = group.getKey();
            UUID meetingId = existing.get(meeting);
            if (meetingId == null) {
                pairIds.add(meeting.ns());
                pairIds.add(meeting.ew());
            } else {
                nodes.addBoards(meetingId, group.getValue());
            }
            transactions.afterCommit(() -> log.info(
                    "schedule_boards_assigned tournament_id={} actor_id={} existing_meeting_id={} round={} table={} ns_pair_id={} ew_pair_id={} team={} boards={}",
                    tournamentId, directorId, meetingId, meeting.round(), meeting.table() + 1, meeting.ns(), meeting.ew(),
                    meeting.team(), group.getValue()));
        }
        if (pairIds.isEmpty()) return;
        Map<UUID, PairDto> byId = pairs.filterByIds(List.copyOf(pairIds)).stream()
                .collect(Collectors.toMap(PairDto::id, Function.identity()));
        nodes.addNodes(grouped.entrySet().stream().filter(entry -> !existing.containsKey(entry.getKey())).map(entry -> {
            Meeting meeting = entry.getKey();
            return new TournamentNode(null, tournamentId, meeting.round(), meeting.table(), entry.getValue(),
                    byId.get(meeting.ns()), byId.get(meeting.ew()), meeting.team());
        }).toList());
    }

    private List<MovementTemplateDto> catalog(Tournament tournament, int boardCount) {
        checkBoardNumber(boardCount);
        UUID id = tournament.getUuid();
        int participants = current.getTournamentRepository().getAllPairs(id).size();
        int registeredTeams = teams.findByTournamentId(id).size();
        int pairSlots = participants < 2 ? 0 : participants + participants % 2;
        int teamPairCount = registeredTeams < 2 ? 0 : 2 * registeredTeams;
        return movements.findTemplates(tournament.getTds(), boardCount, pairSlots, teamPairCount).stream()
                .filter(template -> canApplyTemplate(template, boardCount)).toList();
    }

    private boolean canApplyTemplate(MovementTemplateDto template, int boardCount) {
        try {
            Movement movement = MovementMapper.fromDto(template.movement());
            return boardCount % movement.getBoardSetCount() == 0;
        } catch (thor.bridge_tournament.core.exception.DomainException | IllegalArgumentException ignored) {
            return false;
        }
    }

    private TemplateOption option(MovementTemplateDto template, Map<UUID, UserDto> authors) {
        UserDto author = authors.get(template.authorId());
        String name = author == null ? template.authorLabel() : author.name() + " " + author.surname();
        boolean team = "team_round_robin".equals(template.movement().type());
        String type = team ? "Командное круговое" : "Хауэлл";
        int rounds = template.movement().roundsCount();
        String details = rounds + " тур. · " + type
                + (template.description() == null ? "" : " · " + template.description())
                + (name == null ? "" : " · " + name);
        String compact = rounds + " т. · " + (team ? "Команд." : type)
                + (name == null ? "" : " · " + shortAuthor(name));
        return new TemplateOption(template.id(), details, compact, rounds, template.movement().type(), template.description(), name);
    }

    private String shortAuthor(String name) {
        String[] parts = name.strip().split("\\s+");
        return parts.length == 1 ? parts[0]
                : parts[0].substring(0, parts[0].offsetByCodePoints(0, 1)) + ". " + parts[parts.length - 1];
    }

    private List<PairDto> teamPairs(UUID tournamentId, List<PairDto> participants) {
        Map<UUID, PairDto> byId = participants.stream().collect(Collectors.toMap(PairDto::id, Function.identity()));
        List<PairDto> selected = new ArrayList<>();
        Set<UUID> used = new HashSet<>();
        for (Team team : teams.findByTournamentId(tournamentId)) {
            for (UUID id : List.of(team.firstPairId(), team.secondPairId())) {
                if (!used.add(id) || !byId.containsKey(id)) {
                    throw new DomainValidationException("Для командного движения каждая пара должна входить в одну команду и участвовать в турнире.");
                }
                selected.add(byId.get(id));
            }
        }
        return selected;
    }

    private List<PairDto> participants(UUID id) {
        return pairs.filterByIds(current.getTournamentRepository().getAllPairs(id)).stream()
                .sorted(Comparator.comparing(PairDto::id)).toList();
    }

    private void checkParticipants(UUID tournamentId, Set<UUID> pairIds) {
        if (!new HashSet<>(current.getTournamentRepository().getAllPairs(tournamentId)).containsAll(pairIds)) {
            throw new DomainConflictException("Состав пар изменился. Откройте управление движением заново.");
        }
    }

    private void checkBoardNumber(int board) {
        if (board <= 0) throw new InvalidBoardNumberException(board);
    }

    private Tournament directorTournament(UUID directorId, UUID tournamentId, boolean lock) {
        UUID selected = current.target().getTournamentIdByTd(directorId).orElse(null);
        if (!tournamentId.equals(selected)) throw new TournamentSelectionChangedException(tournamentId, selected);
        Tournament tournament = TournamentMapper.fromDto(lock ? current.getTournamentRepository().getByIdForUpdate(tournamentId)
                : current.getTournamentRepository().getById(tournamentId));
        tournament.checkDirector(directorId);
        if (tournament.getStatus() == TournamentStatus.FINISHED) {
            throw new DomainValidationException("Расписание завершённого турнира закрыто для изменений.");
        }
        return tournament;
    }
}
