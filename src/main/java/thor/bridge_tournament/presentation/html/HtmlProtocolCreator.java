package thor.bridge_tournament.presentation.html;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.DataNode;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.DoubleDummyDto;
import thor.bridge_tournament.core.port.dto.board.OpeningLeadsDto;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentTeamDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentResultsDto;
import thor.bridge_tournament.core.port.dto.tournament_result.PersonalTournamentResultsDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentReportDto;
import thor.bridge_tournament.core.port.dto.tournament_result.PairTournamentResultDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TeamBoardProtocolDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TeamTournamentReportDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TeamTournamentReportDto.Match;
import thor.bridge_tournament.core.port.dto.tournament_result.TeamTournamentReportDto.Standing;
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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Component
public class HtmlProtocolCreator {
    private static final String RESULTS = "results";
    private static final String PROTOCOLS = "protocols";
    private static final String LEAD_STYLES = """
            .lead-title { font-weight: bold; margin: 16px 0 0; line-height: 1.5; }
            .hand { min-width: 0; max-width: 100%; }
            .lead-suit { display: flex; align-items: start; gap: 4px; margin-block: 4px; }
            .lead-suit > :first-child { margin-top: 16px; }
            .lead-ranks { display: flex; flex-wrap: wrap; gap: 4px 2px; min-width: 0; }
            .lead-card { display: grid; text-align: center; min-width: 17px; font-size: 13px; }
            .lead-card b { border-radius: 4px; font: bold 11px/16px Arial, sans-serif; }
            .lead-card .over { color: #07653f; background: #cff2dc; }
            .lead-card .exact { color: #458332; background: #eaf8dc; }
            .lead-card .down { color: #b12924; background: #ffe8e5; }
            """;
    private static final List<String> PBN_SUITS = List.of("s", "h", "d", "c");
    private static final String NO_SCORE = "—";
    private static final List<String> CONTRACT_HEADERS = List.of("Contract", "Declarer", "Lead", "Result");
    private final Map<String, String> suitsMap = Map.of("S", "♠", "H", "♥", "D", "♦", "C", "♣");

    public File create(Map<BoardEntryDto, Double> protocol, String countType) {
        BoardEntryDto example = protocol.entrySet().stream().findFirst().get().getKey();
        return create(new TournamentProtocolDto(example.board(), protocol, countType));
    }

    public File create(TournamentProtocolDto protocol) {
        return create(protocol, null);
    }

    public File create(TournamentProtocolDto protocol, OpeningLeadsDto leads) {
        Document document = createDocument("Protocol for board " + protocol.board().id());
        if (leads != null) document.head().appendElement("style").text(LEAD_STYLES);
        createBoardProtocol(document.body(), protocol.board(), protocol.protocol(), protocol.countType(), Set.of(),
                protocol.teamProtocol(), leads);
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
        Document document = createDocument("Результаты турнира: " + tournamentTitle(results.tournament()));
        createResults(document.body(), results, Set.of());
        return writeDocument(document);
    }

    public File create(TournamentReportDto report) {
        Document document = createDocument("Результаты турнира: " + tournamentTitle(report.results().tournament()));
        Set<UUID> personalPairs = report.personalResults().stream().map(results -> results.pair().id()).collect(Collectors.toSet());
        Element main = reportPage(document, RESULTS);
        navigation(main, "#protocols", "Протоколы");
        createResults(main, report.results(), personalPairs);
        for (PersonalTournamentResultsDto personal : report.personalResults()) {
            Element page = reportPage(document, pairAnchor(personal.pair()));
            navigation(page, "#results", "К результатам");
            createPersonalResults(page, personal, personalPairs, true);
        }
        appendReportProtocols(document, report.protocols(), personalPairs);
        appendReportNavigation(document);
        return writeDocument(document);
    }

    public File create(TeamTournamentReportDto report) {
        String title = tournamentTitle(report.tournament());
        Document document = createDocument("Командные результаты - " + title);
        document.head().selectFirst("style").appendText("""
                 .team-roster { display: block; color: #53616b; margin-top: 4px; font-size: 0.88em; }
                 .match-table { min-width: 1040px; }
                 .match-table .match-pair { display: block; white-space: nowrap; }
                 .match-table .match-score { text-align: center; white-space: nowrap; }
                 """);
        CountType countType = CountType.valueOf(report.tournament().countType());
        String unit = countType == CountType.MP ? "MP" : "IMPs";
        Element main = reportPage(document, RESULTS);
        navigation(main, "#protocols", "Протоколы");
        createTeamStandings(main, report, title, unit);
        Map<UUID, List<Match>> meetings = new HashMap<>();
        Map<UUID, Double> fieldPoints = new HashMap<>();
        for (TournamentProtocolDto protocol : report.protocols()) {
            protocol.protocol().forEach((entry, points) -> fieldPoints.put(entry.id(), points));
        }
        for (Match match : report.matches()) {
            meetings.computeIfAbsent(match.home().id(), id -> new ArrayList<>()).add(match);
            meetings.computeIfAbsent(match.away().id(), id -> new ArrayList<>()).add(match);
            createTeamMatch(reportPage(document, matchAnchor(match)), match, unit, fieldPoints, countType);
        }
        for (TournamentTeamDto team : report.teams()) {
            createTeamPage(reportPage(document, teamAnchor(team)), team, meetings.getOrDefault(team.id(), List.of()), unit);
        }
        appendReportProtocols(document, report.protocols(), Set.of());
        appendReportNavigation(document);
        return writeDocument(document);
    }

    private Element reportPage(Document document, String id) {
        return document.body().appendElement("section").attr("id", id).attr("data-report-page", "");
    }

    private void appendReportProtocols(Document document, List<TournamentProtocolDto> items, Set<UUID> personalPairs) {
        Element protocols = reportPage(document, PROTOCOLS);
        navigation(protocols, "#results", "К результатам");
        protocols.appendElement("h1").addClass("report-title").text("Протоколы сдач");
        for (TournamentProtocolDto protocol : items) {
            if (protocol.protocol().keySet().stream().noneMatch(entry -> entry.status() == BoardEntryStatus.APPROVED)) continue;
            createBoardProtocol(protocols, protocol.board(), protocol.protocol(), protocol.countType(), personalPairs)
                    .attr("id", boardAnchor(protocol.board()));
        }
        if (protocols.select(".board-card").isEmpty()) {
            protocols.appendElement("p").addClass("report-title").text("В турнире пока нет утверждённых результатов сдач.");
        }
    }

    private void appendReportNavigation(Document document) {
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
    }

    private void createTeamStandings(Element page, TeamTournamentReportDto report, String title, String unit) {
        Element card = page.appendElement("div").addClass("board-card");
        Element info = card.appendElement("aside").addClass("board-info");
        info.appendElement("h2").text(title);
        Element metadata = info.appendElement("dl");
        addMetadata(metadata, "Состояние", report.tournament().status().getDisplayName());
        addMetadata(metadata, "Подсчёт", unit);
        Element content = card.appendElement("div").addClass("protocol-table");
        if (report.teams().isEmpty()) {
            content.appendElement("p").addClass("empty-protocol").text("В турнире пока нет команд.");
            return;
        }
        Element table = content.appendElement("table").addClass("results-table");
        appendHeaders(table.appendElement("thead").appendElement("tr"), List.of("Место", "Команда", unit));
        Element body = table.appendElement("tbody");
        Set<UUID> ranked = report.standings().stream().map(standing -> standing.team().id()).collect(Collectors.toSet());
        for (Standing standing : report.standings()) {
            teamStanding(body, standing.team(), Integer.toString(standing.rank()), Integer.toString(standing.points()));
        }
        for (TournamentTeamDto team : report.teams()) {
            if (!ranked.contains(team.id())) {
                teamStanding(body, team, NO_SCORE, NO_SCORE);
            }
        }
    }

    private void teamStanding(Element table, TournamentTeamDto team, String rank, String score) {
        Element row = table.appendElement("tr");
        row.appendElement("td").text(rank);
        appendTeamLink(row.appendElement("td"), team);
        row.appendElement("td").text(score);
    }

    private void createTeamPage(Element page, TournamentTeamDto team, List<Match> matches, String unit) {
        navigation(page, "#results", "К результатам");
        Element report = page.appendElement("article").addClass("personal-report");
        report.appendElement("h1").text(team.name());
        report.appendElement("h2").text("Состав команды");
        report.appendElement("p").text(convertPair(team.firstPair()));
        report.appendElement("p").text(convertPair(team.secondPair()));
        if (matches.isEmpty()) {
            report.appendElement("p").text("У команды пока нет встреч.");
            return;
        }
        Element table = report.appendElement("div").addClass("protocol-table")
                .appendElement("table").addClass("personal-table results-table");
        Element headers = table.appendElement("thead");
        Element group = headers.appendElement("tr");
        group.appendElement("th").attr("scope", "col").attr("rowspan", "2").text("Opponent");
        group.appendElement("th").attr("scope", "colgroup").attr("colspan", "2").text(unit);
        appendHeaders(headers.appendElement("tr"), List.of("You", "Opp"));
        Element body = table.appendElement("tbody");
        for (Match match : matches) {
            boolean home = match.home().id().equals(team.id());
            boolean scored = match.hasScoredBoards();
            Element row = body.appendElement("tr");
            appendTeamLink(row.appendElement("td"), home ? match.away() : match.home());
            appendMatchLink(row, match, scored ? Integer.toString(home ? match.homePoints() : match.awayPoints()) : NO_SCORE);
            appendMatchLink(row, match, scored ? Integer.toString(home ? match.awayPoints() : match.homePoints()) : NO_SCORE);
        }
    }

    private void createTeamMatch(Element page, Match match, String unit, Map<UUID, Double> fieldPoints, CountType countType) {
        navigation(page, "#results", "К результатам");
        Element report = page.appendElement("article").addClass("personal-report");
        report.appendElement("h1").text("Протокол встречи");
        Element heading = report.appendElement("p");
        teamNameLink(heading, match.home());
        heading.appendText(" — ");
        teamNameLink(heading, match.away());
        Element table = report.appendElement("div").addClass("protocol-table")
                .appendElement("table").addClass("match-table personal-table");
        Element header = table.appendElement("thead");
        Element group = header.appendElement("tr");
        String field = countType == CountType.MP ? "MP поля (%)" : "Батлер";
        List<String> roomColumns = List.of("Пары", "Контракт", "Разыгрывающий", "Атака", "Результат", "Очки NS", field);
        group.appendElement("th").attr("colspan", Integer.toString(roomColumns.size())).attr("scope", "colgroup").text("Открытая комната");
        group.appendElement("th").attr("rowspan", "2").attr("scope", "col").text("Сдача");
        group.appendElement("th").attr("colspan", Integer.toString(roomColumns.size())).attr("scope", "colgroup").text("Закрытая комната");
        group.appendElement("th").attr("colspan", "2").attr("scope", "colgroup").text(unit);
        Element columns = header.appendElement("tr");
        appendHeaders(columns, roomColumns);
        appendHeaders(columns, roomColumns);
        appendHeaders(columns, List.of(match.home().name(), match.away().name()));
        Element body = table.appendElement("tbody");
        for (TeamTournamentReportDto.Board board : match.boards()) {
            Element row = body.appendElement("tr");
            appendRoom(row, board.openRoom(), fieldPoints, roomColumns.size());
            row.appendElement("td").appendElement("a").attr("href", "#" + boardAnchor(board.board()))
                    .text(Integer.toString(board.board().number()));
            appendRoom(row, board.closedRoom(), fieldPoints, roomColumns.size());
            row.appendElement("td").addClass("match-score").text(board.scored() ? Integer.toString(board.homePoints()) : NO_SCORE);
            row.appendElement("td").addClass("match-score").text(board.scored() ? Integer.toString(board.awayPoints()) : NO_SCORE);
        }
        Element totals = table.appendElement("tfoot").appendElement("tr");
        totals.appendElement("th").attr("scope", "row").attr("colspan", Integer.toString(2 * roomColumns.size() + 1)).text("Итого");
        boolean scored = match.hasScoredBoards();
        totals.appendElement("th").addClass("match-score").text(scored ? Integer.toString(match.homePoints()) : NO_SCORE);
        totals.appendElement("th").addClass("match-score").text(scored ? Integer.toString(match.awayPoints()) : NO_SCORE);
        if (match.boards().stream().anyMatch(board -> !board.scored())) {
            report.appendElement("p").text("Прочерк в счёте означает, что для сдачи нет двух однозначно сопоставимых результатов.");
        }
    }

    private void appendRoom(Element row, BoardEntryDto entry, Map<UUID, Double> fieldPoints, int columns) {
        if (entry == null) {
            row.appendElement("td").attr("colspan", Integer.toString(columns)).text(NO_SCORE);
            return;
        }
        Element pairs = row.appendElement("td");
        pairs.appendElement("span").addClass("match-pair").text("NS " + convertPair(entry.ns()));
        pairs.appendElement("span").addClass("match-pair").text("EW " + convertPair(entry.ew()));
        appendContractResult(row, entry);
        row.appendElement("td").text(String.format(Locale.ROOT, "%.2f", fieldPoints.get(entry.id())));
    }

    private void appendHeaders(Element row, List<String> labels) {
        for (String label : labels) {
            row.appendElement("th").attr("scope", "col").text(label);
        }
    }

    private void appendTeamLink(Element parent, TournamentTeamDto team) {
        teamNameLink(parent, team);
        parent.appendElement("small").addClass("team-roster")
                .text(team.players().stream().map(this::formatUser).collect(Collectors.joining(", ")));
    }

    private void teamNameLink(Element parent, TournamentTeamDto team) {
        parent.appendElement("a").attr("href", "#" + teamAnchor(team)).text(team.name());
    }

    private void appendMatchLink(Element row, Match match, String score) {
        row.appendElement("td").appendElement("a").attr("href", "#" + matchAnchor(match)).text(score);
    }

    private String teamAnchor(TournamentTeamDto team) {
        return "team-" + team.id();
    }

    private String matchAnchor(Match match) {
        return "match-" + match.home().id() + "-" + match.away().id();
    }

    private void navigation(Element page, String href, String text) {
        page.appendElement("nav").addClass("report-navigation").attr("aria-label", "Навигация по отчёту")
                .appendElement("a").addClass("report-button").attr("href", href).text(text);
    }

    private String tournamentTitle(TournamentDto tournament) {
        String name = tournament.name();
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
        String title = tournamentTitle(tournament);
        Element card = parent.appendElement("div").addClass("board-card");
        Element information = card.appendElement("aside").addClass("board-info");
        information.appendElement("h2").text(title);
        Element metadata = information.appendElement("dl");
        addMetadata(metadata, "Состояние", tournament.status().getDisplayName());
        addMetadata(metadata, "Подсчёт", countType.equals("MP") ? "MP (%)" : countType);
        addMetadata(metadata, "Расписание", tournament.hasSchedule() ? "Запланировано" : "Пусто");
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
        return createBoardProtocol(parent, board, protocol, countType, personalPairs, null, null);
    }

    private Element createBoardProtocol(Element parent, BoardDto board, Map<BoardEntryDto, Double> protocol, String countType,
                                        Set<UUID> personalPairs, TeamBoardProtocolDto teamProtocol, OpeningLeadsDto leads) {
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
        if (board.deal() != null) createDeal(information, board, leads);
        if (board.doubleDummy() != null) createDoubleDummy(information, board.doubleDummy());
        Element tableContainer = boardElement.appendElement("div").addClass("protocol-table");
        createFieldProtocol(tableContainer, protocol, countType, personalPairs);
        if (teamProtocol != null) {
            createTeamBoardProtocol(tableContainer, teamProtocol, countType);
        }
        return boardElement;
    }

    private void createFieldProtocol(Element container, Map<BoardEntryDto, Double> protocol, String countType, Set<UUID> personalPairs) {
        List<Map.Entry<BoardEntryDto, Double>> rows = protocol.entrySet().stream()
                .filter(row -> row.getKey().status() == BoardEntryStatus.APPROVED).toList();
        if (rows.isEmpty()) {
            container.appendElement("p").addClass("empty-protocol").text("Результаты этой сдачи ещё не введены.");
            return;
        }
        Element table = container.appendElement("table");
        Element headers = table.appendElement("tr");
        appendHeaders(headers, CONTRACT_HEADERS);
        appendHeaders(headers, List.of("Points", countType.equalsIgnoreCase("MP") ? "MP (%)" : countType, "NS", "EW", "Author"));
        for (Map.Entry<BoardEntryDto, Double> entry: rows) {
            createRow(entry.getKey(), table, entry.getValue(), personalPairs);
        }
    }

    private void createTeamBoardProtocol(Element container, TeamBoardProtocolDto team, String countType) {
        Element section = container.appendElement("section").addClass("team-board-protocol");
        section.appendElement("h2").text("Командный протокол · " + team.teamName());
        Element table = section.appendElement("table");
        Element headers = table.appendElement("thead").appendElement("tr");
        appendHeaders(headers, List.of("Стол"));
        appendHeaders(headers, CONTRACT_HEADERS);
        boolean matchpoints = CountType.fromStandardName(countType) == CountType.MP;
        appendHeaders(headers, List.of("Очки NS", "NS", "EW"));
        Element body = table.appendElement("tbody");
        appendTeamBoardTable(body, "Ваша пара", team.ownTable());
        appendTeamBoardTable(body, "Сокомандники", team.teammatesTable());
        Integer points = team.teamPoints();
        String score = points == null ? NO_SCORE : ((!matchpoints && points > 0) ? "+" : "") + points + " " + countType;
        section.appendElement("p").addClass("team-board-score").text("Командный результат " + score);
    }

    private void appendTeamBoardTable(Element body, String label, TeamBoardProtocolDto.Table table) {
        Element row = body.appendElement("tr");
        Element heading = row.appendElement("th").attr("scope", "row").text(label);
        heading.appendElement("br");
        heading.appendElement("small").text(convertPair(table.pair()));
        BoardEntryDto entry = table.entry();
        if (entry == null) {
            row.appendElement("td").attr("colspan", Integer.toString(CONTRACT_HEADERS.size() + 3)).text(NO_SCORE);
            return;
        }
        appendContractResult(row, entry);
        row.appendElement("td").text(convertPair(entry.ns()));
        row.appendElement("td").text(convertPair(entry.ew()));
    }

    private void addMetadata(Element metadata, String label, String value) {
        metadata.appendElement("dt").text(label);
        metadata.appendElement("dd").text(value);
    }

    private void createDeal(Element information, BoardDto board, OpeningLeadsDto leads) {
        if (leads != null) {
            Element title = information.appendElement("p").addClass("lead-title").text("Атаки " + leads.leader() + " против ");
            appendSuits(title, leads.contract());
            title.appendText(" " + leads.declarer() + " · результат разыгрывающего");
        }
        Element grid = information.appendElement("div").addClass("hands-grid");
        for (String direction : List.of("N", "W", "E", "S")) {
            Element hand = grid.appendElement("div").addClass("hand").addClass("hand-" + direction.toLowerCase(Locale.ROOT))
                    .attr("data-direction", direction);
            String cards = board.deal().hands().get(direction);
            String[] suits = cards == null ? null : cards.split("\\.", -1);
            if (cards == null) hand.attr("aria-label", "Рука " + direction + " не заполнена");
            for (int i = 0; i < 4; i++) {
                Element line = hand.appendElement("div");
                String suit = PBN_SUITS.get(i);
                appendSuits(line, suit);
                if (leads != null && direction.equals(leads.leader()) && suits != null && !suits[i].isEmpty()) {
                    createLeadSuit(line, suit, suits[i], leads);
                } else {
                    line.appendText(" " + (suits == null ? "?" : suits[i].isEmpty() ? "—" : suits[i].replace("T", "10")));
                }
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

    private void createLeadSuit(Element line, String suit, String ranks, OpeningLeadsDto leads) {
        line.addClass("lead-suit");
        Element cards = line.appendElement("span").addClass("lead-ranks");
        for (char rank : ranks.toCharArray()) {
            String card = suit + rank;
            int value = leads.results().get(card);
            Element item = cards.appendElement("span").addClass("lead-card").attr("data-card", card);
            item.appendElement("b").addClass(value == 0 ? "exact" : value > 0 ? "over" : "down")
                    .text(value == 0 ? "=" : value > 0 ? "+" + value : Integer.toString(value));
            item.appendText(rank == 'T' ? "10" : String.valueOf(rank));
        }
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
        appendContractResult(row, boardEntry);
        row.appendElement("td").text(String.format(Locale.ROOT, "%.2f", duplicatePoints));
        pairName(row.appendElement("td"), boardEntry.ns(), personalPairs, convertPair(boardEntry.ns()));
        pairName(row.appendElement("td"), boardEntry.ew(), personalPairs, convertPair(boardEntry.ew()));
        row.appendElement("td").text(formatUser(boardEntry.writer()));
    }

    private void appendContractResult(Element row, BoardEntryDto boardEntry) {
        appendSuits(row.appendElement("td"), boardEntry.contract());
        row.appendElement("td").text(boardEntry.declarer() != null ? boardEntry.declarer() : "");
        appendSuits(row.appendElement("td"), boardEntry.lead());
        row.appendElement("td").text(convertResult(boardEntry.result()));
        row.appendElement("td").text(String.valueOf(boardEntry.points()));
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
                        ".team-board-protocol { margin-top: 20px; } .team-board-protocol h2 { font-size: 16px; }" +
                        ".team-board-score { font-weight: bold; }" +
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
