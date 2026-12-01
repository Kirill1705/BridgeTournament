package thor.bridge_tournament.presentation.html;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.DataNode;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.DoubleDummyDto;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentResultsDto;
import thor.bridge_tournament.core.port.dto.tournament_result.PersonalTournamentResultsDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentReportDto;
import thor.bridge_tournament.core.port.dto.tournament_result.PairTournamentResultDto;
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
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Component
public class HtmlProtocolCreator {
    private final Map<String, String> suitsMap = Map.of("S", "♠", "H", "♥", "D", "♦", "C", "♣");

    public File create(Map<BoardEntryDto, Double> protocol, String countType) {
        BoardEntryDto example = protocol.entrySet().stream().findFirst().get().getKey();
        return create(new TournamentProtocolDto(example.board(), protocol, countType));
    }

    public File create(TournamentProtocolDto protocol) {
        Document document = createDocument("Protocol for board " + protocol.board().id());
        createBoardProtocol(document, protocol.board(), protocol.protocol(), protocol.countType());
        return writeDocument(document);
    }

    public File create(List<TournamentProtocolDto> protocols) {
        Document document = createDocument("Протоколы турнира");
        List<TournamentProtocolDto> ordered = protocols.stream().sorted(Comparator.comparingInt((TournamentProtocolDto protocol) -> protocol.board().number())
                .thenComparing(protocol -> protocol.board().id())).toList();
        for (TournamentProtocolDto protocol : ordered) {
            createBoardProtocol(document, protocol.board(), protocol.protocol(), protocol.countType());
        }
        if (ordered.isEmpty()) {
            document.body().appendElement("p").text("В турнире пока нет сдач.");
        }
        return writeDocument(document);
    }

    public File create(TournamentResultsDto results) {
        Document document = createDocument("Результаты турнира: " + tournamentTitle(results));
        createResults(document.body(), results, Set.of());
        return writeDocument(document);
    }

    public File create(TournamentReportDto report) {
        Document document = createDocument("Результаты турнира: " + tournamentTitle(report.results()));
        Set<UUID> personalPairs = report.personalResults().stream().map(results -> results.pair().id()).collect(Collectors.toSet());
        Element main = document.body().appendElement("section").attr("id", "results").attr("data-report-page", "");
        navigation(main, "#protocols", "Протоколы");
        createResults(main, report.results(), personalPairs);
        for (PersonalTournamentResultsDto personal : report.personalResults()) {
            Element page = document.body().appendElement("section").attr("id", pairAnchor(personal.pair()))
                    .attr("data-report-page", "");
            navigation(page, "#results", "К результатам");
            createPersonalResults(page, personal, personalPairs, true);
        }
        Element protocols = document.body().appendElement("section").attr("id", "protocols").attr("data-report-page", "");
        navigation(protocols, "#results", "К результатам");
        protocols.appendElement("h1").addClass("report-title").text("Протоколы сдач");
        for (TournamentProtocolDto protocol : report.protocols()) {
            if (protocol.protocol().keySet().stream().noneMatch(entry -> entry.status() == BoardEntryStatus.APPROVED)) continue;
            createBoardProtocol(protocols, protocol.board(), protocol.protocol(), protocol.countType(), personalPairs)
                    .attr("id", boardAnchor(protocol.board()));
        }
        if (protocols.select(".board-card").isEmpty()) {
            protocols.appendElement("p").addClass("report-title").text("В турнире пока нет утверждённых результатов сдач.");
        }
        document.body().appendElement("script").appendChild(new DataNode("""
                (() => {
                    const pages = [...document.querySelectorAll('[data-report-page]')];
                    function navigate() {
                        const target = document.getElementById(location.hash.slice(1)) || document.getElementById('results');
                        const page = target.closest('[data-report-page]');
                        if (!page) return;
                        pages.forEach(candidate => { candidate.hidden = candidate !== page; });
                        requestAnimationFrame(() => target.scrollIntoView({block: 'start'}));
                    }
                    window.addEventListener('hashchange', navigate);
                    navigate();
                })();
                """));
        return writeDocument(document);
    }

    private void navigation(Element page, String href, String text) {
        page.appendElement("nav").addClass("report-navigation").attr("aria-label", "Навигация по отчёту")
                .appendElement("a").addClass("report-button").attr("href", href).text(text);
    }

    private String tournamentTitle(TournamentResultsDto results) {
        String name = results.tournament().name();
        return name == null || name.isBlank() ? "Турнир" : name;
    }

    private String pairAnchor(PairDto pair) {
        return "pair-" + pair.id();
    }

    private String boardAnchor(BoardDto board) {
        return "board-" + board.id();
    }

    private void createResults(Element parent, TournamentResultsDto results, Set<UUID> personalPairs) {
        TournamentDto tournament = results.tournament();
        String countType = CountType.valueOf(tournament.countType()).getFormatStandardName();
        String title = tournamentTitle(results);
        Element card = parent.appendElement("div").addClass("board-card");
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
            for (PairTournamentResultDto rank : results.ranks()) {
                Element row = table.appendElement("tr");
                row.appendElement("td").text(String.valueOf(rank.rank()));
                pairName(row.appendElement("td"), rank.pair(), personalPairs,
                        formatUser(rank.pair().firstPlayer()) + " — " + formatUser(rank.pair().secondPlayer()));
                row.appendElement("td").text(String.format(Locale.ROOT, "%.2f", rank.points()));
                row.appendElement("td").text(rank.masterPoints() == 0 ? "" : String.valueOf(rank.masterPoints()));
            }
        }
    }

    public File create(PersonalTournamentResultsDto results) {
        Document document = createDocument("Персональные результаты: " + results.tournament().name());
        createPersonalResults(document.body(), results, Set.of(), false);
        return writeDocument(document);
    }

    private void createPersonalResults(Element parent, PersonalTournamentResultsDto results, Set<UUID> personalPairs, boolean linkBoards) {
        String countType = CountType.valueOf(results.tournament().countType()).getFormatStandardName();
        Element report = parent.appendElement("section").addClass("personal-report");
        report.appendElement("h1").text(results.tournament().name() == null ? "Турнир" : results.tournament().name());
        report.appendElement("h2").text(formatUser(results.pair().firstPlayer()) + " — " + formatUser(results.pair().secondPlayer()));
        report.appendElement("p").text(results.tournament().status().getDisplayName() + ". " + countType
                + " указаны для оси этой пары; обычные очки — для NS.");
        if (results.boards().isEmpty()) {
            report.appendElement("p").addClass("empty-protocol").text("У пары пока нет утверждённых результатов.");
        } else {
            Element table = report.appendElement("div").addClass("protocol-table").appendElement("table").addClass("personal-table");
            Element header = table.appendElement("thead").appendElement("tr");
            for (String name : List.of("Сдача", "Ось", "Контракт", "Атака", "Результат", "Очки NS",
                    countType.equals("MP") ? "MP (%)" : countType, "Соперники")) header.appendElement("th").text(name);
            Element body = table.appendElement("tbody");
            for (PersonalTournamentResultsDto.BoardResult value : results.boards()) {
                BoardEntryDto entry = value.entry();
                Element row = body.appendElement("tr");
                Element boardNumber = row.appendElement("td");
                if (linkBoards) boardNumber = boardNumber.appendElement("a").attr("href", "#" + boardAnchor(entry.board()));
                boardNumber.text(String.valueOf(entry.board().number()));
                row.appendElement("td").text(value.side().name());
                Element contract = row.appendElement("td");
                appendSuits(contract, entry.contract());
                if (entry.declarer() != null) contract.appendText(" " + entry.declarer());
                appendSuits(row.appendElement("td"), entry.lead());
                row.appendElement("td").text(convertResult(entry.result()));
                row.appendElement("td").text((entry.points() > 0 ? "+" : "") + entry.points());
                row.appendElement("td").text(formatPoints(value.duplicatePoints()));
                pairName(row.appendElement("td"), value.opponents(), personalPairs, convertPair(value.opponents()));
            }
        }
        if (results.result() != null) {
            Element summary = report.appendElement("dl").addClass("personal-summary");
            if (!countType.equals("MP")) addMetadata(summary, "Сумма " + countType + " за сдачи",
                    formatPoints(results.boards().stream().mapToDouble(PersonalTournamentResultsDto.BoardResult::duplicatePoints).sum()));
            addMetadata(summary, countType.equals("MP") ? "Средний MP (%)" : "Суммарный результат (" + countType + ")", formatPoints(results.result().points()));
            addMetadata(summary, "Место в турнире", String.valueOf(results.result().rank()));
        }
    }

    private void pairName(Element parent, PairDto pair, Set<UUID> personalPairs, String text) {
        if (pair != null && personalPairs.contains(pair.id())) {
            parent.appendElement("a").attr("href", "#" + pairAnchor(pair)).text(text);
        } else {
            parent.text(text);
        }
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
        createBoardProtocol(document.body(), board, protocol, countType, Set.of());
    }

    private Element createBoardProtocol(Element parent, BoardDto board, Map<BoardEntryDto, Double> protocol, String countType,
                                        Set<UUID> personalPairs) {
        List<Map.Entry<BoardEntryDto, Double>> rows = protocol.entrySet().stream().filter(row -> row.getKey().status() == BoardEntryStatus.APPROVED).toList();
        Element boardElement = parent.appendElement("div").addClass("board-card");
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
            return boardElement;
        }
        Element table = tableContainer.appendElement("table");
        Element headers = table.appendElement("tr");
        List<String> headerNames = List.of("Contract", "Declarer", "Lead", "Result", "Points",
                countType.equalsIgnoreCase("MP") ? "MP (%)" : countType, "NS", "EW", "Author");
        for (String header: headerNames) {
            headers.appendElement("th").text(header);
        }
        for (Map.Entry<BoardEntryDto, Double> entry: rows) {
            createRow(entry.getKey(), table, entry.getValue(), personalPairs);
        }
        return boardElement;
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
            String cards = board.deal().hands().get(direction);
            String[] suits = cards == null ? null : cards.split("\\.", -1);
            if (cards == null) hand.attr("aria-label", "Рука " + direction + " не заполнена");
            for (int i = 0; i < 4; i++) {
                Element line = hand.appendElement("div");
                appendSuits(line, List.of("S", "H", "D", "C").get(i));
                line.appendText(" " + (suits == null ? "?" : suits[i].isEmpty() ? "—" : suits[i].replace("T", "10")));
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
        Element container = information.appendElement("div").addClass("double-dummy");
        for (List<String> sides : List.of(List.of("N", "S"), List.of("E", "W"))) {
            Element table = container.appendElement("table").addClass("double-dummy-table");
            Element header = table.appendElement("thead").appendElement("tr");
            header.appendElement("th");
            header.appendElement("th").text("БК");
            for (String suit : List.of("S", "H", "D", "C")) appendSuits(header.appendElement("th"), suit);
            Element body = table.appendElement("tbody");
            for (String side : sides) {
                Element row = body.appendElement("tr").attr("data-direction", side);
                row.appendElement("th").attr("scope", "row").text(side);
                DoubleDummyDto.TricksDto value = analysis.tricks().get(side);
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

    private void createRow(BoardEntryDto boardEntry, Element table, double duplicatePoints, Set<UUID> personalPairs) {
        Element row = table.appendElement("tr");
        appendSuits(row.appendElement("td"), boardEntry.contract());
        row.appendElement("td").text(boardEntry.declarer() != null ? boardEntry.declarer() : "");
        appendSuits(row.appendElement("td"), boardEntry.lead());
        row.appendElement("td").text(convertResult(boardEntry.result()));
        row.appendElement("td").text(String.valueOf(boardEntry.points()));
        row.appendElement("td").text(String.format(Locale.ROOT, "%.2f", duplicatePoints));
        pairName(row.appendElement("td"), boardEntry.ns(), personalPairs, convertPair(boardEntry.ns()));
        pairName(row.appendElement("td"), boardEntry.ew(), personalPairs, convertPair(boardEntry.ew()));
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
                        "[hidden] { display: none !important; } a { color: #27647c; }" +
                        ".report-navigation { position: sticky; top: 0; z-index: 1; background: #f9f9f9; padding: 8px 0; max-width: 1400px; margin: 0 auto 16px; }" +
                        ".report-title { max-width: 1400px; margin: 0 auto 16px; } [id^=board-] { scroll-margin-top: 64px; }" +
                        ".report-button { display: inline-block; padding: 10px 16px; border: 1px solid #8ca8bb; border-radius: 4px; background: white; text-decoration: none; }" +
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
