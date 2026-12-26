package thor.bridge_tournament.core.service.access;

import lombok.RequiredArgsConstructor;
import thor.bridge_tournament.core.domain.BoardAccess;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.board.Deal;
import thor.bridge_tournament.core.domain.board.Direction;
import thor.bridge_tournament.core.domain.card.Hand;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.domain.tournament.TournamentNode;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.exception.BoardNotFoundException;
import thor.bridge_tournament.core.exception.BoardEntryStateException;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.ResourceNotFoundException;
import thor.bridge_tournament.core.mapping.BoardEntryMapper;
import thor.bridge_tournament.core.mapping.DealMapper;
import thor.bridge_tournament.core.mapping.TournamentMapper;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.BoardDetailsDto;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.BoardHandConflictDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentEntryConflictDto;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.TournamentService.PlayerRemoval;
import thor.bridge_tournament.core.port.output.PbnReader;
import thor.bridge_tournament.core.port.output.repository.BoardEntryRepository;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentNodeRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentTeamRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentTeamRepository.Team;
import thor.bridge_tournament.core.service.access.TournamentOperationsAccess.Role;
import thor.bridge_tournament.core.service.access.TournamentOperationsQueries.BoardReference;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@RequiredArgsConstructor
public class TournamentOperationsPlans {
    private final TournamentOperationsQueries queries;
    private final TournamentOperationsAccess access;
    private final CurrentTournamentManager current;
    private final TournamentService tournaments;
    private final BoardAccess boardAccess;
    private final BoardRepository boards;
    private final BoardEntryRepository entries;
    private final TournamentNodeRepository nodes;
    private final TournamentTeamRepository teams;
    private final PbnReader pbnReader;

    public Preview transition(UUID actor, UUID id, String transition) {
        Tournament tournament = access.require(actor, id, Role.DIRECTOR);
        TournamentOperationsQueries.Readiness readiness = queries.readiness(actor, id, transition);
        if (!readiness.blockers().isEmpty()) throw readiness.blockers().getFirst();
        String effect = switch (transition) {
            case "start" -> "Запустить турнир.";
            case "publish_preliminary" -> "Опубликовать предварительные результаты и уведомить игроков.";
            case "finish" -> "Завершить турнир и закрыть обычный ввод и подтверждение результатов.";
            default -> throw new IllegalArgumentException("Invalid transition");
        };
        List<BoardEntryDto> approved = "start".equals(transition) ? List.of() : entries.findByTournamentId(id);
        List<TournamentOperationsQueries.PendingEntry> pending = "start".equals(transition) ? List.of()
                : queries.confirmations(actor, id, "tournament");
        String summary = tournament.getName() + ". " + effect + " " + String.join(" ", readiness.warnings());
        return new Preview(true, summary, List.of(tournamentState(tournament), readiness.roster(),
                teams.findByTournamentId(id), nodes.getSchedule(id), approved, pending,
                boards.getBoardsForTournament(id)), readiness);
    }

    public Preview participant(UUID actor, UUID id, Role role, UUID player, UUID replacement, String operation) {
        Tournament tournament = access.require(actor, id, role);
        UserDto profile = current.getUserRepository().getById(player);
        Optional<PairDto> pair = queries.playerPair(player, id);
        List<Team> affected = pair.map(p -> teams.findByTournamentId(id).stream()
                .filter(team -> team.contains(p.id())).toList()).orElseGet(List::of);
        String effect;
        Object detail;
        List<UUID> removed = List.of();
        if ("add_tournament_director".equals(operation)) {
            effect = "Назначить судьёй " + person(profile) + ".";
            detail = profile;
        } else if (replacement != null) {
            tournament.checkPlayerCanBeReplaced();
            UserDto newPlayer = current.getUserRepository().getById(replacement);
            effect = "Заменить " + person(profile) + " на " + person(newPlayer) + ". Пара и её результаты сохраняются.";
            detail = List.of(profile, newPlayer);
        } else {
            if (role == Role.PLAYER) tournament.checkPlayerCanLeave();
            else tournament.checkParticipantsCanBeChanged();
            List<UserDto> participants = pair.map(p -> List.of(p.firstPlayer(), p.secondPlayer())).orElse(List.of(profile));
            removed = participants.stream().map(UserDto::id).toList();
            effect = "Снять с турнира " + participants.stream().map(TournamentOperationsPlans::person)
                    .collect(Collectors.joining(", ")) + ". Сыгранные результаты сохраняются."
                    + (affected.isEmpty() ? "" : " Затронуты команды: " + teamNames(affected) + ".");
            if (role == Role.DIRECTOR) {
                PlayerRemoval removal = tournaments.previewPlayerRemoval(actor, player);
                if (!removal.unplayed().isEmpty()) {
                    effect += " Из расписания будут удалены назначения сдач: " + removal.unplayed().size() + ".";
                }
                detail = removal;
            } else {
                detail = participants;
            }
        }
        return new Preview(true, tournament.getName() + ". " + effect, List.of(tournamentState(tournament),
                Optional.ofNullable(detail), pair, affected, entries.findDraftsForPlayers(id, removed),
                current.getTournamentRepository().getAllPlayerIds(id).stream().sorted().toList()), detail);
    }

    public Preview registerTeam(UUID actor, UUID id, UUID first, UUID second, String name) {
        Tournament tournament = access.require(actor, id, Role.DIRECTOR);
        PairDto firstPair = queries.pair(id, first);
        PairDto secondPair = queries.pair(id, second);
        List<Team> previous = teams.findByTournamentId(id).stream()
                .filter(team -> team.contains(first) || team.contains(second)).sorted(Comparator.comparing(Team::id)).toList();
        String summary = "Записать команду «" + name + "» в турнире «" + tournament.getName() + "»: "
                + pairName(firstPair) + " и " + pairName(secondPair) + ".";
        if (!previous.isEmpty()) {
            summary += " Прежние команды распадутся: " + teamNames(previous) + ".";
        }
        if (tournament.isTeamMovement()) summary += " Изменение состава команд может повлиять на командный зачёт.";
        return new Preview(!previous.isEmpty() || tournament.isTeamMovement(),
                summary, List.of(tournamentState(tournament), firstPair, secondPair, previous),
                previous.stream().map(Team::id).collect(Collectors.toUnmodifiableSet()));
    }

    public Preview dissolveTeam(UUID actor, UUID id, Role role, UUID teamId) {
        Tournament tournament = access.require(actor, id, role);
        tournament.checkParticipantsCanBeChanged();
        UUID ownPair = teamId == null ? queries.playerPair(actor, id).map(PairDto::id).orElseThrow(() ->
                new ResourceNotFoundException("У вас нет пары в этом турнире.")) : null;
        Team team = teams.findByTournamentId(id).stream().filter(candidate ->
                teamId == null ? candidate.contains(ownPair) : candidate.id().equals(teamId)).findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Команда не найдена в этом турнире."));
        return new Preview(true, "Распустить команду «" + team.name() + "» в турнире «" + tournament.getName()
                + "». Обе пары останутся в турнире."
                + (tournament.isTeamMovement() ? " Изменение состава команд может повлиять на командный зачёт." : ""),
                List.of(tournamentState(tournament), team), team.id());
    }

    public Preview withdraw(UUID actor, UUID id, UUID pairId, int number) {
        Tournament tournament = access.require(actor, id, Role.DIRECTOR);
        tournament.checkBoardCanBeWithdrawn();
        PairDto pair = queries.pair(id, pairId);
        TournamentNode node = nodes.findNode(pair.firstPlayer().id(), id, number)
                .orElseThrow(() -> new ResourceNotFoundException("Для пары нет назначения или результата на этой сдаче."));
        BoardDto board = boards.findByTournament(id, number).orElseThrow(() -> new BoardNotFoundException(number));
        Optional<BoardEntryDto> result = entries.findByMeeting(node.id(), board.id())
                .map(BoardEntryMapper::withCalculatedPoints);
        if (node.round() == 0 && result.isEmpty()) {
            throw new ResourceNotFoundException("У пары нет результата на этой сдаче.");
        }
        String summary = "Сдача " + number + " в турнире «" + tournament.getName() + "», встреча "
                + pairName(node.ns()) + " против " + pairName(node.ew()) + ". "
                + (result.isEmpty() ? "Сдача будет отложена на доигровку."
                : node.round() == 0 ? "Результат будет удалён." : "Результат будет удалён, сдача снята со встречи.");
        return new Preview(true, summary, List.of(tournamentState(tournament), node, result,
                nodes.findWithdrawnUnplayedBoards(List.of(node.id()))), new Withdrawal(pair.firstPlayer().id(), result.orElse(null)));
    }

    public Preview directorEntry(UUID actor, UUID id, int number, UUID meetingId, UUID nsPair, UUID ewPair,
                                 Integer revision, String enteredResult) {
        Tournament tournament = access.require(actor, id, Role.DIRECTOR);
        tournament.checkHasStarted();
        List<TournamentNode> available = meetingId == null ? List.of()
                : tournament.getStatus() == TournamentStatus.FINISHED ? nodes.findRecordedMeetings(id, number)
                : nodes.findByBoardNumber(id, number);
        TournamentNode selected = meetingId == null ? null : available.stream()
                .filter(node -> meetingId.equals(node.id())).findFirst().orElseThrow(() ->
                        new ResourceNotFoundException("Встреча не найдена на этой сдаче."));
        if (selected == null && (nsPair == null || ewPair == null || nsPair.equals(ewPair))) {
            throw new DomainValidationException("Укажите две разные пары NS и EW.");
        }
        PairDto first = selected == null ? queries.pair(id, nsPair) : selected.ns();
        PairDto second = selected == null ? queries.pair(id, ewPair) : selected.ew();
        Optional<BoardDto> board = boards.findByTournament(id, number);
        List<TournamentNode> related = Stream.of(nodes.findNode(first.firstPlayer().id(), id, number),
                nodes.findNode(second.firstPlayer().id(), id, number)).flatMap(Optional::stream).distinct().toList();
        Optional<TournamentNode> same = related.stream().filter(node -> matches(node, first, second)).findFirst();
        if (selected != null && same.filter(node -> node.id().equals(selected.id())).isEmpty()) {
            throw new DomainValidationException("Встреча изменилась. Выберите её заново.");
        }
        Optional<BoardEntryDto> previous = same.flatMap(node -> board.flatMap(b -> entries.findByMeeting(node.id(), b.id())));
        if (revision != null && previous.map(BoardEntryDto::revision).filter(revision::equals).isEmpty()) {
            throw new DomainValidationException("Версия результата изменилась. Перечитайте протокол сдачи.");
        }
        if (tournament.getStatus() == TournamentStatus.FINISHED && previous.isEmpty()) {
            throw new DomainValidationException("После завершения можно исправить уже записанный результат.");
        }
        if (related.stream().anyMatch(node -> node.round() > 0 && !matches(node, first, second))) {
            throw new BoardEntryStateException(BoardEntryStateException.Reason.SCHEDULE_CONFLICT);
        }
        List<TournamentEntryConflictDto> conflicts = related.stream().filter(node -> !matches(node, first, second))
                .map(node -> new TournamentEntryConflictDto(node.id(), node.ns(), node.ew(),
                        board.flatMap(b -> entries.findByMeeting(node.id(), b.id())).orElse(null))).toList();
        String summary = "Сдача " + number + " в турнире «" + tournament.getName() + "». "
                + pairName(first) + " против " + pairName(second) + ". Запись: " + enteredResult + "."
                + (previous.isPresent() ? " Прежний результат будет заменён." : "")
                + (conflicts.isEmpty() ? "" : " Сдача будет снята со встреч: " + conflicts.stream().map(conflict ->
                        pairName(conflict.ns()) + " против " + pairName(conflict.ew())
                                + (conflict.entry() == null ? "" : " (результат будет удалён)"))
                        .collect(Collectors.joining("; ")) + ".");
        DirectorEntry data = new DirectorEntry(first.firstPlayer().id(), second.firstPlayer().id(), conflicts, previous.orElse(null));
        return new Preview(previous.isPresent() || !conflicts.isEmpty(), summary,
                List.of(tournamentState(tournament), first, second, same, previous, conflicts), data);
    }

    public Preview importPbn(UUID actor, UUID id, String pbn) {
        Tournament tournament = access.require(actor, id, Role.DIRECTOR);
        Map<Integer, BoardDetailsDto> decoded = pbnReader.read(pbn);
        List<BoardDto> previous = boards.getBoardsForTournament(id).stream().filter(board -> decoded.containsKey(board.number()))
                .sorted(Comparator.comparingInt(BoardDto::number)).toList();
        Set<Integer> existing = previous.stream().map(BoardDto::number).collect(Collectors.toSet());
        List<Integer> created = decoded.keySet().stream().filter(number -> !existing.contains(number)).sorted().toList();
        List<Integer> changed = previous.stream().filter(board -> tournament.canSetDeal(board.deal() != null))
                .map(BoardDto::number).toList();
        String summary = "Импорт PBN в «" + tournament.getName() + "». Новые сдачи: " + created
                + ". Заполняемые или заменяемые расклады: " + changed + ".";
        return new Preview(true, summary, List.of(tournamentState(tournament), previous), Map.of("created", created, "updated", changed));
    }

    public Preview attach(UUID actor, UUID id, int boardId, boolean lock) {
        Tournament tournament = access.require(actor, id, Role.DIRECTOR);
        BoardAccess.Target target = boardAccess.getById(actor, boardId, lock);
        List<UUID> linked = boards.getTournamentIds(boardId);
        boolean shared = linked.stream().anyMatch(other -> !other.equals(id));
        String summary = "Добавить сдачу " + target.board().number() + " в «" + tournament.getName() + "»."
                + (shared ? " Эта сдача уже используется в другом турнире." : "");
        return new Preview(shared, summary, List.of(tournamentState(tournament), target.board(), linked), target.board());
    }

    public Preview hand(UUID actor, BoardReference ref, Direction direction, String hand, String resolution, boolean lock) {
        BoardAccess.Target target = target(actor, ref, lock, true);
        BoardDto board = target.board();
        for (Tournament tournament : target.tournaments()) tournament.checkHandCanBeEntered(actor);
        Deal deal = DealMapper.fromDto(board.deal());
        String previous = board.deal() == null ? null : board.deal().hands().get(direction.name());
        Set<Direction> conflicts = deal == null ? Set.of() : deal.conflictingHands(direction, Hand.fromPbn(hand.strip()));
        BoardHandConflictDto.Confirmation confirmation = null;
        if (!conflicts.isEmpty() && resolution != null) {
            confirmation = new BoardHandConflictDto.Confirmation(new BoardHandConflictDto(board.id(), board.deal(), conflicts),
                    BoardHandConflictDto.Resolution.valueOf(resolution));
        }
        String summary = "Сохранить руку " + direction + " в сдаче " + boardNumber(ref, board) + "."
                + (previous == null ? "" : " Существующая рука будет заменена.")
                + (conflicts.isEmpty() ? "" : " Конфликтуют руки " + conflicts + ". "
                        + ("CLEAR_ALL".equals(resolution) ? "Прежний расклад будет очищен." : "Конфликтующие руки будут очищены."));
        return new Preview(previous != null || !conflicts.isEmpty(), summary, stamp(target), new HandChange(previous, confirmation, conflicts));
    }

    public Preview clearDeal(UUID actor, BoardReference ref, boolean lock) {
        BoardAccess.Target target = target(actor, ref, lock, false);
        return new Preview(true, "Очистить расклад и минимакс в сдаче " + target.board().number() + ".",
                stamp(target), target.board().number());
    }

    private BoardAccess.Target target(UUID actor, BoardReference ref, boolean lock, boolean allowNew) {
        if (ref.boardId() != null) return boardAccess.getById(actor, ref.boardId(), lock);
        Tournament tournament = boardAccess.getCurrentTournament(actor, ref.tournamentId(), false);
        Optional<BoardDto> found = lock ? boards.findByTournamentForUpdate(ref.tournamentId(), ref.boardNumber())
                : boards.findByTournament(ref.tournamentId(), ref.boardNumber());
        BoardDto board = found.orElseGet(() -> {
            if (!allowNew) throw new BoardNotFoundException(ref.boardNumber());
            return new BoardDto(null, ref.boardNumber(), null, null);
        });
        return new BoardAccess.Target(board, List.of(tournament));
    }

    private static List<?> stamp(BoardAccess.Target target) {
        return List.of(target.board(), target.tournaments().stream().map(TournamentOperationsPlans::tournamentState).toList());
    }

    private static int boardNumber(BoardReference ref, BoardDto board) {
        return ref.boardNumber() == null ? board.number() : ref.boardNumber();
    }

    private static boolean matches(TournamentNode node, PairDto first, PairDto second) {
        return node.ns().id().equals(first.id()) && node.ew().id().equals(second.id())
                || node.ns().id().equals(second.id()) && node.ew().id().equals(first.id());
    }

    private static Object tournamentState(Tournament tournament) {
        return TournamentMapper.toDto(tournament);
    }

    private static String person(UserDto user) {
        return user.name() + " " + user.surname();
    }

    private static String pairName(PairDto pair) {
        return pair == null ? "—" : person(pair.firstPlayer()) + " / " + person(pair.secondPlayer());
    }

    private static String teamNames(List<Team> teams) {
        return teams.stream().map(Team::name).collect(Collectors.joining(", "));
    }

    public record Preview(boolean confirmation, String summary, List<?> snapshot, Object detail) {}
    public record Withdrawal(UUID playerId, BoardEntryDto saved) {}
    public record DirectorEntry(UUID first, UUID second, List<TournamentEntryConflictDto> conflicts, BoardEntryDto saved) {}
    public record HandChange(String previous, BoardHandConflictDto.Confirmation confirmation, Set<Direction> conflicts) {}
}
