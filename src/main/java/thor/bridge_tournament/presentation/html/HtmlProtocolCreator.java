package thor.bridge_tournament.presentation.html;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.DoubleDummyDto;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentResultsDto;
import thor.bridge_tournament.core.port.dto.tournament_result.PersonalTournamentResultsDto;
import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.domain.board.BoardEntryStatus;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Comparator;

@Component
public class HtmlProtocolCreator {
    private final Map<String, String> suitsMap = Map.of("S", "♠", "H", "♥", "D", "♦", "C", "♣");

    public File create(Map<BoardEntryDto, Double> protocol, String countType) {
        BoardEntryDto example = protocol.entrySet().stream().findFirst().get().getKey();
        int boardId = example.board().id();
        Document document = createDocument("Protocol for board " + boardId);
        createBoardProtocol(document, example.board(), protocol, countType);
        return writeDocument(document);
    }

    public File create(List<TournamentProtocolDto> protocols) {
        Document document = createDocument("Протоколы турнира");
        var ordered = protocols.stream().sorted(Comparator.comparingInt((TournamentProtocolDto protocol) -> protocol.board().number())
                .thenComparing(protocol -> protocol.board().id())).toList();
        for (var protocol : ordered) {
            createBoardProtocol(document, protocol.board(), protocol.protocol(), protocol.countType());
        }
        if (ordered.isEmpty()) {
            document.body().appendElement("p").text("В турнире пока нет сдач.");
        }
        return writeDocument(document);
    }

    public File create(TournamentResultsDto results) {
        var tournament = results.tournament();
        String countType = CountType.valueOf(tournament.countType()).getFormatStandardName();
        String title = tournament.name() == null || tournament.name().isBlank() ? "Турнир" : tournament.name();
        Document document = createDocument("Результаты турнира: " + title);
        Element card = document.body().appendElement("div").addClass("board-card");
        Element information = card.appendElement("aside").addClass("board-info");
        information.appendElement("h2").text(title);
        Element metadata = information.appendElement("dl");
        addMetadata(metadata, "Состояние", tournament.status().getDisplayName());
        addMetadata(metadata, "Движение", tournament.withMovement() ? "С движением" : "Без движения");
        addMetadata(metadata, "Подсчёт", countType.equals("MP") ? "MP (%)" : countType);
        if (tournament.boards() != null) {
            addMetadata(metadata, "Сдач", tournament.boards().toString());
        }
        if (tournament.rounds() != null) {
            addMetadata(metadata, "Туры", tournament.rounds().toString());
        }
        Element tableContainer = card.appendElement("div").addClass("protocol-table");
        if (results.ranks().isEmpty()) {
            tableContainer.appendElement("p").addClass("empty-protocol").text("Результаты ещё не введены.");
        } else {
            Element table = tableContainer.appendElement("table").addClass("results-table");
            Element header = table.appendElement("tr");
            for (String name : List.of("Место", "Пара", countType.equals("MP") ? "MP (%)" : countType, "МБ")) {
                header.appendElement("th").text(name);
            }
            for (var rank : results.ranks()) {
                Element row = table.appendElement("tr");
                row.appendElement("td").text(String.valueOf(rank.rank()));
                row.appendElement("td").text(formatUser(rank.pair().firstPlayer()) + " — " + formatUser(rank.pair().secondPlayer()));
                row.appendElement("td").text(String.format(Locale.ROOT, "%.2f", rank.points()));
                row.appendElement("td").text(rank.masterPoints() == 0 ? "" : String.valueOf(rank.masterPoints()));
            }
        }
        return writeDocument(document);
    }

    public File create(PersonalTournamentResultsDto results) {
        String countType = CountType.valueOf(results.tournament().countType()).getFormatStandardName();
        Document document = createDocument("Персональные результаты: " + results.tournament().name());
        var report = document.body().appendElement("section").addClass("personal-report");
        report.appendElement("h1").text(results.tournament().name() == null ? "Турнир" : results.tournament().name());
        report.appendElement("h2").text(formatUser(results.pair().firstPlayer()) + " — " + formatUser(results.pair().secondPlayer()));
        report.appendElement("p").text(results.tournament().status().getDisplayName() + ". " + countType
                + " указаны для вашей оси; обычные очки — для NS.");
        if (results.boards().isEmpty()) {
            report.appendElement("p").addClass("empty-protocol").text("У пары пока нет утверждённых результатов.");
        } else {
            var table = report.appendElement("div").addClass("protocol-table").appendElement("table").addClass("personal-table");
            var header = table.appendElement("thead").appendElement("tr");
            for (String name : List.of("Сдача", "Ось", "Контракт", "Атака", "Результат", "Очки NS",
                    countType.equals("MP") ? "MP (%)" : "IMP", "Соперники")) header.appendElement("th").text(name);
            var body = table.appendElement("tbody");
            for (var value : results.boards()) {
                var entry = value.entry();
                var row = body.appendElement("tr");
                row.appendElement("td").text(String.valueOf(entry.board().number()));
                row.appendElement("td").text(value.side().name());
                var contract = row.appendElement("td");
                appendSuits(contract, entry.contract());
                if (entry.declarer() != null) contract.appendText(" " + entry.declarer());
                appendSuits(row.appendElement("td"), entry.lead());
                row.appendElement("td").text(convertResult(entry.result()));
                row.appendElement("td").text((entry.points() > 0 ? "+" : "") + entry.points());
                row.appendElement("td").text(formatPoints(value.duplicatePoints()));
                row.appendElement("td").text(convertPair(value.opponents()));
            }
        }
        if (results.result() != null) {
            var summary = report.appendElement("dl").addClass("personal-summary");
            if (countType.equals("IMP")) addMetadata(summary, "Сумма IMP за сдачи",
                    formatPoints(results.boards().stream().mapToDouble(PersonalTournamentResultsDto.BoardResult::duplicatePoints).sum()));
            addMetadata(summary, countType.equals("MP") ? "Средний MP (%)" : "Суммарный результат (IMP)", formatPoints(results.result().points()));
            addMetadata(summary, "Место в турнире", String.valueOf(results.result().rank()));
        }
        return writeDocument(document);
    }

    private String formatPoints(double value) {
        return String.format(Locale.ROOT, "%.2f", value == 0 ? 0d : value);
    }

    private Document createDocument(String title) {
        Document document = Document.createShell("");
        document.outputSettings().prettyPrint();
        document.title(title);
        document.head().appendElement("meta").attr("charset", "UTF-8");
        document.head().appendElement("meta").attr("name", "viewport").attr("content", "width=device-width, initial-scale=1");
        createStyles(document);
        return document;
    }

    private void createBoardProtocol(Document document, BoardDto board, Map<BoardEntryDto, Double> protocol, String countType) {
        var rows = protocol.entrySet().stream().filter(row -> row.getKey().status() == BoardEntryStatus.APPROVED).toList();
        Element boardElement = document.body().appendElement("div").addClass("board-card");
        if (board.deal() != null) boardElement.addClass("has-deal");
        if (board.doubleDummy() != null) boardElement.addClass("has-analysis");
        Element information = boardElement.appendElement("aside").addClass("board-info");
        information.appendElement("h2").text("Сдача " + board.number());
        Element metadata = information.appendElement("dl");
        addMetadata(metadata, "ID в системе", board.id() != null ? board.id().toString() : "—");
        addMetadata(metadata, "Сдающий", board.dealer().toUpperCase(Locale.ROOT));
        addMetadata(metadata, "Зональность", switch (board.vulnerable().toUpperCase(Locale.ROOT)) {
            case "-", "NO_ONE" -> "Никто";
            case "NS" -> "NS";
            case "EW" -> "EW";
            case "ALL" -> "Все";
            default -> board.vulnerable();
        });
        addMetadata(metadata, "Подсчёт", countType.equalsIgnoreCase("MP") ? "MP (%)" : countType);
        if (board.deal() != null) createDeal(information, board);
        if (board.doubleDummy() != null) createDoubleDummy(information, board.doubleDummy());
        Element tableContainer = boardElement.appendElement("div").addClass("protocol-table");
        if (rows.isEmpty()) {
            tableContainer.appendElement("p").addClass("empty-protocol").text("Результаты этой сдачи ещё не введены.");
            return;
        }
        Element table = tableContainer.appendElement("table");
        Element headers = table.appendElement("tr");
        List<String> headerNames = List.of("Contract", "Declarer", "Lead", "Result", "Points",
                countType.equalsIgnoreCase("MP") ? "MP (%)" : countType, "NS", "EW", "Author");
        for (String header: headerNames) {
            headers.appendElement("th").text(header);
        }
        for (Map.Entry<BoardEntryDto, Double> entry: rows) {
            createRow(entry.getKey(), table, entry.getValue());
        }
    }

    private void addMetadata(Element metadata, String label, String value) {
        metadata.appendElement("dt").text(label);
        metadata.appendElement("dd").text(value);
    }

    private void createDeal(Element information, BoardDto board) {
        Element grid = information.appendElement("div").addClass("hands-grid");
        for (String direction : List.of("N", "W", "E", "S")) {
            Element hand = grid.appendElement("div").addClass("hand").addClass("hand-" + direction.toLowerCase(Locale.ROOT))
                    .attr("data-direction", direction);
            String[] suits = board.deal().hands().get(direction).split("\\.", -1);
            for (int i = 0; i < suits.length; i++) {
                Element line = hand.appendElement("div");
                appendSuits(line, List.of("S", "H", "D", "C").get(i));
                line.appendText(" " + (suits[i].isEmpty() ? "—" : suits[i].replace("T", "10")));
            }
        }
        Element center = grid.appendElement("div").addClass("hand-center");
        compassDirection(center.appendElement("div"), "N", board.dealer());
        Element middle = center.appendElement("div");
        compassDirection(middle, "W", board.dealer());
        middle.appendText(" " + board.number() + " ");
        compassDirection(middle, "E", board.dealer());
        compassDirection(center.appendElement("div"), "S", board.dealer());
    }

    private void compassDirection(Element parent, String direction, String dealer) {
        Element label = parent.appendElement("span").attr("data-direction", direction);
        if (direction.equalsIgnoreCase(dealer)) {
            label.appendElement("strong").appendElement("u").text(direction);
        } else {
            label.text(direction);
        }
    }

    private void createDoubleDummy(Element information, DoubleDummyDto analysis) {
        information.appendElement("p").addClass("double-dummy-title").text("Взятки на открытых картах");
        var container = information.appendElement("div").addClass("double-dummy");
        for (var sides : List.of(List.of("N", "S"), List.of("E", "W"))) {
            var table = container.appendElement("table").addClass("double-dummy-table");
            var header = table.appendElement("thead").appendElement("tr");
            header.appendElement("th");
            header.appendElement("th").text("БК");
            for (String suit : List.of("S", "H", "D", "C")) appendSuits(header.appendElement("th"), suit);
            var body = table.appendElement("tbody");
            for (String side : sides) {
                var row = body.appendElement("tr").attr("data-direction", side);
                row.appendElement("th").attr("scope", "row").text(side);
                var value = analysis.tricks().get(side);
                for (int tricks : List.of(value.noTrump(), value.spades(), value.hearts(), value.diamonds(), value.clubs())) {
                    row.appendElement("td").text(String.valueOf(tricks));
                }
            }
        }
    }

    private File writeDocument(Document document) {
        try {
            File file = File.createTempFile("bridge-protocol-", ".html");
            try (FileWriter writer = new FileWriter(file, StandardCharsets.UTF_8)) {
                writer.write(document.outerHtml());
            }
            return file;

        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private void appendSuits(Element cell, String value) {
        if (value == null) {
            return;
        }
        if (value.equalsIgnoreCase("pass")) {
            cell.text("PASS");
            return;
        }
        for (char character : value.toUpperCase(Locale.ROOT).toCharArray()) {
            String suit = String.valueOf(character);
            String suitClass = switch (suit) {
                case "S", "♠" -> "spade";
                case "H", "♥" -> "heart";
                case "D", "♦" -> "diamond";
                case "C", "♣" -> "club";
                default -> null;
            };
            if (suitClass == null) {
                cell.appendText(suit);
            } else {
                cell.appendElement("span").addClass(suitClass).text(suitsMap.getOrDefault(suit, suit));
            }
        }
    }

    private void createRow(BoardEntryDto boardEntry, Element table, double duplicatePoints) {
        Element row = table.appendElement("tr");
        appendSuits(row.appendElement("td"), boardEntry.contract());
        row.appendElement("td").text(boardEntry.declarer() != null ? boardEntry.declarer() : "");
        appendSuits(row.appendElement("td"), boardEntry.lead());
        row.appendElement("td").text(convertResult(boardEntry.result()));
        row.appendElement("td").text(String.valueOf(boardEntry.points()));
        row.appendElement("td").text(String.format(Locale.ROOT, "%.2f", duplicatePoints));
        row.appendElement("td").text(convertPair(boardEntry.ns()));
        row.appendElement("td").text(convertPair(boardEntry.ew()));
        row.appendElement("td").text(formatUser(boardEntry.writer()));
    }

    private String convertResult(int result) {
        if (result == 0) {
            return "=";
        }
        if (result > 0) {
            return "+" + result;
        }
        else {
            return String.valueOf(result);
        }
    }

    private String convertPair(PairDto pair) {
        if (pair == null) {
            return "";
        }
        return formatUser(pair.firstPlayer()) + " & " + formatUser(pair.secondPlayer());
    }

    private String formatUser(UserDto user) {
        String fullName = ((user.surname() == null ? "" : user.surname().strip()) + " " +
                (user.name() == null ? "" : user.name().strip())).strip();
        return fullName.isEmpty() ? "Пользователь без имени" : fullName;
    }

    private Element createStyles(Document document) {
        Element style = document.head().appendElement("style");
        style.text(
                "* { box-sizing: border-box; }" +
                        "body { font-family: Arial, sans-serif; font-size: 13px; color: #333; background: #f9f9f9; margin: 0; padding: 16px; }" +
                        ".board-card { display: grid; grid-template-columns: 190px minmax(0, 1fr); gap: 18px; align-items: start; background: white; border: 1px solid #ccc; max-width: 1400px; margin: 0 auto 20px; padding: 15px; box-shadow: 0 2px 4px rgba(0,0,0,0.1); }" +
                        ".board-info { background: #f5f7fa; border: 1px solid #dde2e8; padding: 14px; border-radius: 4px; }" +
                        ".board-info h2 { margin: 0 0 16px; font-size: 20px; overflow-wrap: anywhere; }" +
                        ".board-info dl { margin: 0; } .board-info dt { margin-top: 12px; color: #666; font-size: 11px; }" +
                        ".board-info dd { margin: 4px 0 0; font-weight: bold; font-size: 14px; }" +
                        ".board-card.has-deal, .board-card.has-analysis { grid-template-columns: 340px minmax(0, 1fr); }" +
                        ".protocol-table { min-width: 0; overflow-x: auto; } .empty-protocol { color: #666; padding: 12px 0; }" +
                        "@media (max-width: 700px) { body { padding: 8px; } .board-card, .board-card.has-deal, .board-card.has-analysis { grid-template-columns: 1fr; gap: 12px; padding: 12px; } .board-info dl { display: grid; grid-template-columns: auto 1fr; gap: 8px 16px; } .board-info dt, .board-info dd { margin: 0; } }" +
                        ".top-section { display: flex; justify-content: space-between; margin-bottom: 15px; font-weight: bold; }" +
                        ".hands-grid { display: grid; grid-template-columns: minmax(0, 1fr) 50px minmax(0, 1fr); gap: 8px 4px; align-items: center; margin-top: 18px; }" +
                        ".hand { font: 12px/1.5 monospace; white-space: nowrap; }" +
                        ".hand-n { grid-column: 1 / 4; grid-row: 1; text-align: left; justify-self: center; }" +
                        ".hand-w { grid-column: 1; grid-row: 2; text-align: left; justify-self: end; }" +
                        ".hand-center { grid-column: 2; grid-row: 2; display: grid; grid-template-rows: repeat(3, 1fr); align-items: center; align-self: stretch; text-align: center; border: 1px solid #777; padding: 0 3px; background: #f0f0f0; }" +
                        ".hand-e { grid-column: 3; grid-row: 2; text-align: left; justify-self: start; }" +
                        ".hand-s { grid-column: 1 / 4; grid-row: 3; text-align: left; justify-self: center; }" +
                        ".spade { color: black; } .heart { color: red; } .diamond { color: #ff8c00; } .club { color: gray; }" +
                        "table { width: 100%; border-collapse: collapse; font-size: 12px; min-width: 700px; }" +
                        ".results-table { min-width: 0; }" +
                        "th, td { border: 1px solid #ddd; padding: 6px; text-align: left; }" +
                        "th { background-color: #e6e6e6; font-weight: bold; }" +
                        "tr:nth-child(even) { background-color: #fcfcfc; }" +
                        ".double-dummy-title { margin: 18px 0 6px; font-size: 12px; }" +
                        ".double-dummy { display: grid; grid-template-columns: 1fr 1fr; gap: 8px; }" +
                        ".double-dummy-table { min-width: 0; font-size: 11px; }" +
                        ".double-dummy-table th, .double-dummy-table td { padding: 3px 2px; text-align: center; border-color: #b8ceb8; }" +
                        ".double-dummy-table th { background-color: #e8f3e8; }" +
                        ".personal-report { max-width: 1400px; margin: 0 auto; background: white; padding: 16px; border: 1px solid #ccc; }" +
                        ".personal-report h1, .personal-report h2, .personal-report > p { text-align: center; }" +
                        ".personal-report h1 { font-size: 20px; } .personal-report h2 { font-size: 16px; color: #27647c; }" +
                        ".personal-table th { background: #e0f6df; } .personal-table th, .personal-table td { border-color: #8ca8bb; text-align: center; }" +
                        ".personal-table td:nth-child(3), .personal-table td:nth-child(4) { white-space: nowrap; }" +
                        ".personal-summary { display: grid; grid-template-columns: auto auto; gap: 10px 24px; max-width: 550px; margin: 24px auto 0; }" +
                        ".personal-summary dt { text-align: right; } .personal-summary dd { margin: 0; font-weight: bold; }"
        );
        return style;
    }
}
