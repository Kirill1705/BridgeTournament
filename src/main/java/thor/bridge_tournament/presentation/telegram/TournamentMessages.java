package thor.bridge_tournament.presentation.telegram;

import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.movement.PairMovementEntryDto;
import thor.bridge_tournament.core.port.dto.movement.PairMovementNextRoundInfo;
import thor.bridge_tournament.core.port.dto.tournament.TournamentPlayers;
import thor.bridge_tournament.core.port.dto.tournament.TournamentTeamDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;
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
    public static final int MENU_BUTTON_LENGTH = 28;
    public static final String TEAM_MOVEMENT_CHANGE_WARNING = "Командное движение уже запланировано. Изменение состава может повлиять на командный зачёт, в том числе по сыгранным сдачам.\n\n";
    private static final String PAIR_COUNT_LABEL = "Пары: ";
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
        List<String> lines = new ArrayList<>();
        lines.add("Участники турнира: " + (players.pairs().size() * 2 + players.playersWithOutPair().size()));
        lines.add("");
        addPairLines(lines, players, false);
        lines.add("");
        addTeamLines(lines, players.teams(), false);
        sendLines(client, chatId, lines);
    }

    public static void pairs(TelegramClient client, long chatId, TournamentPlayers players) throws TelegramApiException {
        List<String> lines = new ArrayList<>();
        addPairLines(lines, players, true);
        sendLines(client, chatId, lines);
    }

    public static void teams(TelegramClient client, long chatId, List<TournamentTeamDto> teams) throws TelegramApiException {
        List<String> lines = new ArrayList<>();
        addTeamLines(lines, teams, true);
        if (teams.isEmpty()) lines.add("Команды ещё не добавлены.");
        sendLines(client, chatId, lines);
    }

    private static void addPairLines(List<String> lines, TournamentPlayers players, boolean numbered) {
        lines.add(PAIR_COUNT_LABEL + players.pairs().size());
        List<String> pairs = players.pairs().stream().map(TournamentMessages::pairNames).sorted(String.CASE_INSENSITIVE_ORDER).toList();
        int index = 1;
        for (String pair : pairs) {
            lines.add((numbered ? index++ + ") " : "• ") + pair);
        }
        if (pairs.isEmpty()) {
            lines.add("Пары ещё не добавлены.");
        }
        lines.add("\nБез пары: " + players.playersWithOutPair().size());
        sortedUsers(players.playersWithOutPair()).forEach(player -> lines.add("• " + user(player)));
        if (players.playersWithOutPair().isEmpty()) {
            lines.add("Игроков без пары нет.");
        }
    }

    private static void addTeamLines(List<String> lines, List<TournamentTeamDto> teams, boolean numbered) {
        lines.add("Команды: " + teams.size());
        int index = 1;
        for (TournamentTeamDto team : teams) {
            lines.add((numbered ? index++ + ") " : "• ") + team.name());
            if (team.firstPair() != null) {
                lines.add("  " + pairNames(team.firstPair()));
            }
            if (team.secondPair() != null) {
                lines.add("  " + pairNames(team.secondPair()));
            }
        }
    }

    private static String pairNames(PairDto pair) {
        return user(pair.firstPlayer()) + " — " + user(pair.secondPlayer());
    }

    public static String tournamentName(String name) {
        return name == null || name.isBlank() ? "Без названия" : shorten(name, 200);
    }

    public static String currentSummary(TournamentDto tournament, int pairCount) {
        return "Турнир: " + tournamentName(tournament.name())
                + "\nСостояние: " + tournament.status().getDisplayName()
                + "\nПодсчёт: " + CountType.valueOf(tournament.countType()).getFormatStandardName()
                + "\n" + PAIR_COUNT_LABEL + pairCount;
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
            next.additionalMeetings().forEach(meeting -> addMovementLines(lines, meeting));
        }
        lines.add("Осталось записать: " + boardNumbers(next.dealsNotPlayed()));
        if (!next.dealsNotPlayed().isEmpty()) {
            lines.add("\nДля ввода результата сдачи используйте /boards → «Ввести результат».");
        }
        sendLines(client, chatId, lines);
    }

    public static String movementTableLabel(PairMovementEntryDto meeting) {
        return "Тур " + meeting.round() + ", стол " + (meeting.table() + 1);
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

    public static void sendLines(TelegramClient client, long chatId, List<String> lines) throws TelegramApiException {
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
