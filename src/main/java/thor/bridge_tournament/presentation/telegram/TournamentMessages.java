package thor.bridge_tournament.presentation.telegram;

import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.movement.PairMovementEntryDto;
import thor.bridge_tournament.core.port.dto.movement.PairMovementNextRoundInfo;
import thor.bridge_tournament.core.port.dto.tournament.TournamentPlayers;
import thor.bridge_tournament.core.port.dto.tournament.TournamentTeamDto;
import thor.bridge_tournament.core.port.dto.tournament.CurrentTournamentsDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;
import thor.bridge_tournament.core.port.dto.tournament.TeamTournamentStartDto;
import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.port.dto.tournament_result.PairTournamentResultDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TeamTournamentReportDto;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.function.Function;
import java.util.stream.Stream;

public final class TournamentMessages {
    private TournamentMessages() {}

    public static String user(UserDto user) {
        String fullName = Stream.of(user.name(), user.surname())
                .filter(value -> value != null && !value.isBlank())
                .map(value -> shorten(value.strip().replaceAll("\\s+", " "), 80))
                .reduce((first, last) -> first + " " + last).orElse("");
        String username = user.username() == null ? "" : user.username().strip().replaceFirst("^@", "");
        String handle = username.isBlank() ? "" : "@" + shorten(username.replaceAll("\\s+", " "), 64);
        if (fullName.isEmpty()) {
            return handle.isEmpty() ? "Пользователь без имени" : handle;
        }
        return handle.isEmpty() ? fullName : fullName + " (" + handle + ")";
    }

    public static List<UserDto> sortedUsers(List<UserDto> users) {
        return users.stream().sorted(Comparator.comparing(TournamentMessages::user, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(UserDto::id)).toList();
    }

    public static List<UserDto> allPlayers(TournamentPlayers participants) {
        return sortedUsers(Stream.concat(participants.playersWithOutPair().stream(), participants.pairs().stream()
                        .flatMap(pair -> Stream.of(pair.firstPlayer(), pair.secondPlayer())))
                .collect(Collectors.toMap(UserDto::id, Function.identity(), (first, second) -> first)).values().stream().toList());
    }

    public static String shorten(String text, int length) {
        return text.codePointCount(0, text.length()) <= length ? text
                : text.substring(0, text.offsetByCodePoints(0, length - 1)) + "…";
    }

    public static void send(TelegramClient client, long chatId, String text) throws TelegramApiException {
        client.execute(SendMessage.builder().chatId(chatId).text(text).build());
    }

    public static void directors(TelegramClient client, long chatId, List<UserDto> directors) throws TelegramApiException {
        var lines = new ArrayList<String>();
        lines.add("Судьи турнира: " + directors.size());
        if (directors.isEmpty()) {
            lines.add("Список судей пуст.");
        }
        int index = 1;
        for (UserDto director : sortedUsers(directors)) {
            lines.add(index++ + ". " + user(director));
        }
        sendLines(client, chatId, lines);
    }

    public static void players(TelegramClient client, long chatId, TournamentPlayers players) throws TelegramApiException {
        var lines = new ArrayList<String>();
        addPlayerLines(lines, players);
        sendLines(client, chatId, lines);
    }

    private static void addPlayerLines(List<String> lines, TournamentPlayers players) {
        lines.add("Участники турнира: " + (players.pairs().size() * 2 + players.playersWithOutPair().size()));
        lines.add("\nПары: " + players.pairs().size());
        players.pairs().stream().map(pair -> "• " + user(pair.firstPlayer()) + " — " + user(pair.secondPlayer()))
                .sorted(String.CASE_INSENSITIVE_ORDER).forEach(lines::add);
        if (players.pairs().isEmpty()) {
            lines.add("Пары ещё не добавлены.");
        }
        lines.add("\nБез пары: " + players.playersWithOutPair().size());
        sortedUsers(players.playersWithOutPair()).forEach(player -> lines.add("• " + user(player)));
        if (players.playersWithOutPair().isEmpty()) {
            lines.add("Игроков без пары нет.");
        }
        lines.add("\nКоманды: " + players.teams().size());
        for (TournamentTeamDto team : players.teams()) {
            lines.add("• " + team.name());
            if (team.firstPair() != null) {
                lines.add("  " + user(team.firstPair().firstPlayer()) + " — " + user(team.firstPair().secondPlayer()));
            }
            if (team.secondPair() != null) {
                lines.add("  " + user(team.secondPair().firstPlayer()) + " — " + user(team.secondPair().secondPlayer()));
            }
        }
    }

    public static void current(TelegramClient client, long chatId, CurrentTournamentsDto current) throws TelegramApiException {
        var lines = new ArrayList<String>();
        CurrentTournamentsDto.TournamentDetails player = current.playerTournament();
        CurrentTournamentsDto.TournamentDetails director = current.directorTournament();
        if (player != null && director != null && player.tournament().id().equals(director.tournament().id())) {
            addCurrentTournament(lines, "Вы игрок и судья", player);
        } else {
            addCurrentTournament(lines, "Вы игрок", player);
            lines.add("");
            addCurrentTournament(lines, "Вы судья", director);
        }
        sendLines(client, chatId, lines);
    }

    private static void addCurrentTournament(List<String> lines, String role, CurrentTournamentsDto.TournamentDetails details) {
        lines.add(role);
        if (details == null) {
            lines.add("Текущего турнира нет.");
            return;
        }
        TournamentDto tournament = details.tournament();
        lines.add("Турнир: " + (tournament.name() == null ? "Без названия" : shorten(tournament.name(), 200)));
        lines.add("ID: " + tournament.id());
        lines.add("Состояние: " + tournament.status().getDisplayName());
        lines.add("Подсчёт: " + CountType.valueOf(tournament.countType()).getFormatStandardName()
                + "; " + (tournament.withMovement() ? "с движением" : "без движения"));
        addPlayerLines(lines, details.players());
    }

    public static void results(TelegramClient client, long chatId, List<PairTournamentResultDto> results) throws TelegramApiException {
        var lines = new ArrayList<String>();
        lines.add("Текущие результаты турнира");
        if (results.isEmpty()) {
            lines.add("Результаты сдач ещё не записаны.");
        } else {
            lines.add(results.getFirst().countType().equals("MP") ? "Подсчёт: средний MP (%)" : "Подсчёт: сумма IMP");
            for (PairTournamentResultDto result : results) {
                lines.add("\n" + result.rank() + ". " + user(result.pair().firstPlayer()) + " — " + user(result.pair().secondPlayer()));
                lines.add(String.format(Locale.ROOT, "%.2f %s; МБ: %d", result.points(), result.countType().equals("MP") ? "%" : "IMP", result.masterPoints()));
            }
            lines.add("\nПока ввод продолжается, очки и места могут меняться.");
        }
        sendLines(client, chatId, lines);
    }

    public static void teamResults(TelegramClient client, long chatId, TeamTournamentReportDto report) throws TelegramApiException {
        List<String> lines = new ArrayList<>();
        lines.add("Командные результаты турнира");
        String unit = CountType.valueOf(report.tournament().countType()).getFormatStandardName();
        if (report.standings().isEmpty()) {
            lines.add("Пока нет сдач с результатами обоих столов.");
        }
        for (TeamTournamentReportDto.Standing result : report.standings()) {
            lines.add(result.rank() + ". " + result.team().name() + " — " + result.points() + " " + unit);
        }
        sendLines(client, chatId, lines);
    }

    public static void movementCard(TelegramClient client, long chatId, List<PairMovementEntryDto> card) throws TelegramApiException {
        movementCard(client, chatId, card, "Карточка движения вашей пары", "В расписании пока нет встреч вашей пары.");
    }

    public static void movementCardByTd(TelegramClient client, long chatId, UserDto player, List<PairMovementEntryDto> card) throws TelegramApiException {
        movementCard(client, chatId, card, "Карточка движения пары игрока " + user(player),
                "В расписании пока нет встреч выбранной пары.");
    }

    private static void movementCard(TelegramClient client, long chatId, List<PairMovementEntryDto> card,
                                     String title, String emptyMessage) throws TelegramApiException {
        var lines = new ArrayList<String>();
        lines.add(title);
        if (card.isEmpty()) {
            lines.add(emptyMessage);
        }
        card.stream().sorted(Comparator.comparingInt(PairMovementEntryDto::round))
                .forEach(meeting -> addMovementLines(lines, meeting));
        sendLines(client, chatId, lines);
    }

    public static void movementNextRound(TelegramClient client, long chatId, PairMovementNextRoundInfo next) throws TelegramApiException {
        var lines = new ArrayList<String>();
        if (next.movementEntry() == null) {
            lines.add("Основное расписание пройдено. Снятые сдачи для доигрывания:");
            next.withdrawnMeetings().forEach(meeting -> addMovementLines(lines, meeting));
        } else {
            lines.add("Ближайший незавершённый игровой тур вашей пары (туры отдыха пропущены)");
            addMovementLines(lines, next.movementEntry());
        }
        lines.add("Осталось записать: " + boardNumbers(next.dealsNotPlayed()));
        if (!next.dealsNotPlayed().isEmpty()) {
            lines.add("\nДля ввода результата сдачи используйте /addtournamententry.");
        }
        sendLines(client, chatId, lines);
    }

    public static String movementTableLabel(PairMovementEntryDto meeting) {
        return "Тур " + meeting.round() + ", стол " + (meeting.table() + 1);
    }

    public static void teamMovementStarted(TelegramClient client, long chatId, TeamTournamentStartDto started) throws TelegramApiException {
        List<String> lines = new ArrayList<>();
        lines.add("Командный турнир начат.");
        if (started.unassignedPairs() > 0 || started.unpairedPlayers() > 0) {
            lines.add("Вне расписания — пар без команды: " + started.unassignedPairs() + ", игроков без пары: " + started.unpairedPlayers() + ".");
        }
        lines.add("\nРаскладка одного комплекта для каждого тура. В строке указаны первые сдачи за столами.");
        lines.add("После сигнала передайте коробку следующему активному столу по возрастанию номеров. "
                + "Последний стол передаёт на первый. Если есть резерв, последний стол кладёт сдачу в конец очереди, "
                + "а первый берёт из её начала. Стол без сдачи ждёт следующего шага. "
                + "После указанного числа шагов тур окончен.");
        for (TeamTournamentStartDto.RelayRound round : started.relay()) {
            String placement = round.tables().stream().map(table -> "стол " + table.number() + " — "
                    + (table.firstBoard() == null ? "ждёт" : "сдача " + table.firstBoard())).collect(Collectors.joining(", "));
            String reserve = round.reserve().isEmpty() ? "" : ". Очередь резерва — " + boardNumbers(round.reserve());
            lines.add("\nТур " + round.round() + ", шагов " + round.steps() + ". " + placement + reserve + ".");
        }
        sendLines(client, chatId, lines);
    }

    private static void addMovementLines(List<String> lines, PairMovementEntryDto meeting) {
        if (meeting.isRest()) {
            lines.add("\nТур " + meeting.round() + " — отдых. Встречи и сдач нет.");
            return;
        }
        lines.add("\n" + movementTableLabel(meeting) + ", ось " + meeting.pairSide());
        lines.add("Соперники: " + (meeting.opponents() == null ? "нет"
                : user(meeting.opponents().firstPlayer()) + " — " + user(meeting.opponents().secondPlayer())));
        lines.add("Сдачи: " + boardNumbers(meeting.boards()));
    }

    private static String boardNumbers(List<Integer> boards) {
        return boards.isEmpty() ? "нет" : boards.stream().sorted().distinct().map(String::valueOf).collect(Collectors.joining(", "));
    }

    private static void sendLines(TelegramClient client, long chatId, List<String> lines) throws TelegramApiException {
        var message = new StringBuilder();
        for (String line : lines) {
            if (message.length() + line.length() + 1 > 4000) {
                send(client, chatId, message.toString());
                message.setLength(0);
            }
            if (!message.isEmpty()) {
                message.append('\n');
            }
            message.append(line);
        }
        if (!message.isEmpty()) {
            send(client, chatId, message.toString());
        }
    }
}
