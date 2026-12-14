package thor.bridge_tournament.presentation.html;

import org.jsoup.nodes.DataNode;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.DocumentType;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;
import thor.bridge_tournament.core.domain.movement.MovementBodyNode;
import thor.bridge_tournament.core.domain.movement.ScheduledBoard;
import thor.bridge_tournament.core.domain.movement.ScheduledBoard.Placement;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.movement.MovementDto;
import thor.bridge_tournament.core.port.dto.movement.MovementTemplateDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.input.TournamentScheduleService.Schedule;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
public class HtmlMovementCreator {
    private static final String TITLE = "Движение турнира";
    private static final String STYLES = """
            :root { color-scheme: light; }
            body { margin: 0; padding: 16px; background: #f5f7fa; color: #172534;
                   font: 14px/1.35 system-ui, sans-serif; }
            main { max-width: 860px; margin: auto; }
            h1 { font-size: 24px; margin: 0 0 4px; }
            h2 { font-size: 16px; margin: 0 0 6px; }
            header p { margin: 0; }
            nav { display: flex; flex-wrap: wrap; gap: 4px; margin: 12px 0; }
            nav a { text-decoration: none; padding: 5px 8px; border: 1px solid #cad7e2;
                    border-radius: 4px; color: #13557c; background: #fff; }
            section { margin: 16px 0; }
            table { width: 100%; table-layout: fixed; border-collapse: collapse; background: #fff; }
            th, td { border: 1px solid #d5dee6; text-align: left; vertical-align: top; padding: 5px 7px; }
            thead th { background: #e6edf4; }
            thead th:first-child { width: 14%; }
            thead th:last-child { width: 22%; }
            tbody tr:nth-child(even) { background: #f4f7fb; }
            tbody th, .boards { font-variant-numeric: tabular-nums; }
            td, tbody th { overflow-wrap: anywhere; }
            .pair span, small { display: block; }
            small { color: #41576c; }
            @media (max-width: 500px) { body { padding: 8px; font-size: 13px; } th, td { padding: 4px; } }
            @media print { body { padding: 0; background: #fff; } nav { display: none; }
                           h2 { break-after: avoid; } tr { break-inside: avoid; } }
            """;

    public String create(Schedule schedule) {
        Document document = document(TITLE);
        Element main = document.body().appendElement("main");
        Element header = main.appendElement("header");
        header.appendElement("h1").text(TITLE);
        String name = schedule.tournamentName();
        header.appendElement("p").text("Турнир: " + (name == null || name.isBlank() ? "Без названия" : name));

        Map<Integer, Map<Seats, List<ScheduledBoard>>> rounds = rounds(schedule.boards());
        if (rounds.isEmpty()) {
            main.appendElement("p").text("В турнире пока нет запланированных встреч.");
            return document.outerHtml();
        }
        appendNavigation(main, rounds.keySet());
        Map<UUID, PairDto> pairs = schedule.knownPairs().stream().collect(Collectors.toMap(PairDto::id, Function.identity()));
        rounds.forEach((round, meetings) -> appendRound(main, round, meetings, pairs));
        return document.outerHtml();
    }

    public String createTemplate(MovementTemplateDto template) {
        String title = template.description() == null || template.description().isBlank()
                ? "Шаблон движения" : template.description();
        Document document = document(title);
        Element main = document.body().appendElement("main");
        Element header = main.appendElement("header");
        header.appendElement("h1").text(title);
        MovementDto movement = template.movement();
        header.appendElement("p").text(movement.type() + " · Пар: " + movement.pairsCount() + " · Туров: " + movement.roundsCount());
        Map<Integer, List<MovementBodyNode>> rounds = movement.body().stream().collect(
                Collectors.groupingBy(MovementBodyNode::roundNumber, TreeMap::new, Collectors.toList()));
        appendNavigation(main, rounds.keySet());
        rounds.forEach((round, meetings) -> {
            Element body = appendRoundTable(main, round, "Набор сдач");
            meetings.stream().sorted(Comparator.comparingInt(MovementBodyNode::tableNumber)).forEach(meeting -> {
                Element row = body.appendElement("tr");
                row.appendElement("th").attr("scope", "row").text(Integer.toString(meeting.tableNumber() + 1));
                row.appendElement("td").text(Integer.toString(meeting.ns()));
                row.appendElement("td").text(Integer.toString(meeting.ew()));
                row.appendElement("td").addClass("boards").text(Integer.toString(meeting.boardSetNumber()));
            });
        });
        return document.outerHtml();
    }

    private Document document(String title) {
        Document document = Document.createShell("");
        document.prependChild(new DocumentType("html", "", ""));
        document.selectFirst("html").attr("lang", "ru");
        document.title(title);
        document.head().appendElement("meta").attr("charset", "UTF-8");
        document.head().appendElement("meta").attr("name", "viewport").attr("content", "width=device-width, initial-scale=1");
        document.head().appendElement("style").appendChild(new DataNode(STYLES));
        return document;
    }

    private void appendNavigation(Element main, Collection<Integer> rounds) {
        if (rounds.size() > 1) {
            Element nav = main.appendElement("nav").attr("aria-label", "Туры");
            rounds.forEach(round -> nav.appendElement("a").attr("href", "#round-" + round).text("Тур " + round));
        }
    }

    private Map<Integer, Map<Seats, List<ScheduledBoard>>> rounds(List<ScheduledBoard> scheduled) {
        Map<Integer, Map<Seats, List<ScheduledBoard>>> rounds = new TreeMap<>();
        List<ScheduledBoard> ordered = scheduled.stream().filter(board -> board.placement().round() > 0)
                .sorted(Comparator.comparingInt((ScheduledBoard board) -> board.placement().table())
                        .thenComparingInt(board -> board.placement().board())).toList();
        for (ScheduledBoard board : ordered) {
            Placement slot = board.placement();
            Seats seats = new Seats(slot.table() + 1, slot.ns(), slot.ew(), slot.team());
            rounds.computeIfAbsent(slot.round(), unused -> new LinkedHashMap<>())
                    .computeIfAbsent(seats, unused -> new ArrayList<>()).add(board);
        }
        return rounds;
    }

    private void appendRound(Element main, int round, Map<Seats, List<ScheduledBoard>> meetings, Map<UUID, PairDto> pairs) {
        Element body = appendRoundTable(main, round, "Сдачи");
        for (Map.Entry<Seats, List<ScheduledBoard>> meeting : meetings.entrySet()) {
            Seats seats = meeting.getKey();
            Element row = body.appendElement("tr");
            Element tableNumber = row.appendElement("th").attr("scope", "row").text(Integer.toString(seats.table()));
            if (seats.team()) tableNumber.appendElement("small").attr("title", "Командная встреча").text("Команд.");
            appendPair(row, pairs.get(seats.ns()));
            appendPair(row, pairs.get(seats.ew()));
            List<ScheduledBoard> boards = meeting.getValue();
            Element boardCell = row.appendElement("td").addClass("boards").text(boardRanges(boards));
            List<ScheduledBoard> withdrawn = boards.stream().filter(ScheduledBoard::withdrawn).toList();
            if (!withdrawn.isEmpty()) boardCell.appendElement("small").text("Сняты: " + boardRanges(withdrawn));
        }
    }

    private Element appendRoundTable(Element main, int round, String lastColumn) {
        Element section = main.appendElement("section").attr("id", "round-" + round);
        section.appendElement("h2").text("Тур " + round);
        Element table = section.appendElement("table");
        Element columns = table.appendElement("thead").appendElement("tr");
        for (String column : List.of("Стол", "NS", "EW", lastColumn)) {
            columns.appendElement("th").attr("scope", "col").text(column);
        }
        return table.appendElement("tbody");
    }

    private void appendPair(Element row, PairDto pair) {
        Element cell = row.appendElement("td").addClass("pair");
        if (pair == null) {
            cell.text("—");
            return;
        }
        cell.appendElement("span").text(playerName(pair.firstPlayer()));
        cell.appendElement("span").text(playerName(pair.secondPlayer()));
    }

    private String playerName(UserDto user) {
        String name = (Objects.toString(user.surname(), "") + " " + Objects.toString(user.name(), "")).strip();
        return name.isBlank() ? "Без имени" : name;
    }

    private String boardRanges(List<ScheduledBoard> boards) {
        List<Integer> numbers = boards.stream().map(board -> board.placement().board()).distinct().toList();
        List<String> ranges = new ArrayList<>();
        int first = numbers.getFirst();
        int last = first;
        for (int number : numbers.subList(1, numbers.size())) {
            if ((long) number - last > 1) {
                ranges.add(range(first, last));
                first = number;
            }
            last = number;
        }
        ranges.add(range(first, last));
        return String.join(", ", ranges);
    }

    private String range(int first, int last) {
        return first == last ? Integer.toString(first) : first + "–" + last;
    }

    private record Seats(int table, UUID ns, UUID ew, boolean team) {
    }
}
