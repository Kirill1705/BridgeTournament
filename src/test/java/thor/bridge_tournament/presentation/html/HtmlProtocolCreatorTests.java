package thor.bridge_tournament.presentation.html;

import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.domain.tournament.TeamTournamentCalculator;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.DoubleDummyDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentTeamDto;
import thor.bridge_tournament.core.port.dto.tournament_result.PairTournamentResultDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentResultsDto;
import thor.bridge_tournament.core.port.dto.tournament_result.PersonalTournamentResultsDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentReportDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TeamTournamentReportDto;
import thor.bridge_tournament.core.domain.board.PairSide;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

public class HtmlProtocolCreatorTests {
    @Test
    public void partialDealDistinguishesUnknownHandsFromVoidsAndKeepsCompass() throws Exception {
        var deal = new thor.bridge_tournament.core.port.dto.board.DealDto(Map.of("N", "AT64..J9854.KQJ6"));
        Document document = read(creator.create(List.of(new TournamentProtocolDto(
                new BoardDto(1, 1, "N", "-", deal), Map.of(), "IMP"))));
        assertEquals(4, document.select(".hand").size());
        assertEquals(16, document.select(".hand > div").size());
        assertEquals(List.of("♠ A1064", "♥ —", "♦ J9854", "♣ KQJ6"), document.select(".hand-n > div").eachText());
        assertEquals(List.of("♠ ?", "♥ ?", "♦ ?", "♣ ?"), document.select(".hand-e > div").eachText());
        assertEquals(3, document.select(".hand[aria-label]").size());
        assertEquals(List.of("N"), document.select(".hand-center strong u").eachText());
    }
    @ParameterizedTest
    @CsvSource({"IMP,false", "IMP,true", "MP,false", "MP,true"})
    public void unifiedReportLinksOnlyIncludedPairsAndPlayedBoardProtocolsWithoutExternalResources(String countType, boolean extended) throws Exception {
        var opponent = new PairDto(UUID.randomUUID(), new UserDto(UUID.randomUUID(), "opponent", "<script>bad()</script>", "Сидоров", 5d), named);
        var tournament = new TournamentDto(UUID.randomUUID(), named.id(), List.of(named.id()), CountType.fromStandardName(countType).name(),
                null, null, "Клубный турнир", TournamentStatus.FINISHED, false);
        var board = new BoardDto(107, 7, "N", "-");
        var entry = new BoardEntryDto(UUID.randomUUID(), board, pair, opponent, named, "4H", "N", "sK", 0, 420);
        var draftBoard = new BoardDto(108, 8, "E", "NS");
        var draft = new BoardEntryDto(UUID.randomUUID(), draftBoard, pair, opponent, named, "7NT", "N", null, 0, 1520,
                thor.bridge_tournament.core.domain.board.BoardEntryStatus.DRAFT, 1);
        var ownRank = new PairTournamentResultDto(1, pair, 100d, countType, 1);
        var otherRank = new PairTournamentResultDto(2, opponent, 0d, countType, 0);
        var own = new PersonalTournamentResultsDto(tournament, pair,
                List.of(new PersonalTournamentResultsDto.BoardResult(entry, PairSide.NS, opponent, 100d)), ownRank);
        var other = new PersonalTournamentResultsDto(tournament, opponent,
                List.of(new PersonalTournamentResultsDto.BoardResult(entry, PairSide.EW, pair, countType.equals("MP") ? 0d : -100d)), otherRank);
        List<TournamentProtocolDto> protocols = List.of(new TournamentProtocolDto(board, Map.of(entry, 100d), countType),
                new TournamentProtocolDto(draftBoard, Map.of(draft, 0d), countType));
        var report = new TournamentReportDto(new TournamentResultsDto(tournament, List.of(ownRank, otherRank)), protocols,
                extended ? List.of(own, other) : List.of(own));
        Document document = read(creator.create(report));
        assertEquals(extended ? 4 : 3, document.select("[data-report-page]").size());
        Elements mainLinks = document.select("#results .results-table a");
        assertEquals(extended ? 2 : 1, mainLinks.size());
        assertEquals("#pair-" + pair.id(), mainLinks.getFirst().attr("href"));
        Element personal = document.getElementById("pair-" + pair.id());
        assertEquals("#results", personal.selectFirst("nav a").attr("href"));
        assertEquals("#board-107", personal.selectFirst("tbody tr td:first-child a").attr("href"));
        Element opponents = personal.selectFirst("tbody tr td:last-child");
        assertEquals(extended ? 1 : 0, opponents.select("a").size());
        if (extended) assertEquals("#pair-" + opponent.id(), opponents.selectFirst("a").attr("href"));
        else assertNull(document.getElementById("pair-" + opponent.id()));
        assertEquals(List.of("Сдача 7"), document.select("#protocols .board-card h2").eachText());
        assertEquals("#protocols", document.selectFirst("#results nav a").attr("href"));
        assertEquals("#results", document.selectFirst("#protocols nav a").attr("href"));
        assertNotNull(document.getElementById("board-107"));
        for (Element link : document.select("a[href]")) {
            assertTrue(link.attr("href").startsWith("#"));
            assertNotNull(document.getElementById(link.attr("href").substring(1)), "Every link must resolve within this file");
        }
        assertEquals(1, document.select("style").size());
        assertEquals(1, document.select("script").size());
        assertTrue(document.select("script[src], link, img").isEmpty());
        assertFalse(document.outerHtml().contains("@partner"));
        assertFalse(document.selectFirst("script").data().contains("bad()"));
    }

    @Test
    public void emptyUnifiedReportContainsStandingsAndANavigableEmptyProtocolSection() throws Exception {
        var tournament = new TournamentDto(UUID.randomUUID(), named.id(), List.of(named.id()), "MP", null, null,
                "Турнир", TournamentStatus.CREATED, false);
        Document document = read(creator.create(new TournamentReportDto(new TournamentResultsDto(tournament, List.of()), List.of(), List.of())));
        assertEquals(2, document.select("[data-report-page]").size());
        assertTrue(document.select("#results").text().contains("Результаты ещё не введены"));
        assertTrue(document.select("#protocols").text().contains("пока нет утверждённых результатов"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"IMP", "MP"})
    public void teamReportComparesOppositeTablesAndLinksEveryLevel(String unit) throws Exception {
        CountType countType = CountType.fromStandardName(unit);
        TournamentDto tournament = new TournamentDto(UUID.randomUUID(), named.id(), List.of(named.id()), countType.name(),
                null, null, "Командник", TournamentStatus.FINISHED, false);
        TournamentTeamDto home = new TournamentTeamDto(new UUID(0, 1), "А <script>", pair,
                new PairDto(UUID.randomUUID(), named, username));
        TournamentTeamDto away = new TournamentTeamDto(new UUID(0, 2), "Б",
                new PairDto(UUID.randomUUID(), named, username), new PairDto(UUID.randomUUID(), username, named));
        BoardDto first = new BoardDto(107, 7, "N", "-");
        BoardDto second = new BoardDto(108, 8, "W", "NS");
        BoardDto third = new BoardDto(109, 9, "E", "EW");
        BoardDto incomplete = new BoardDto(110, 10, "S", "ALL");
        TeamTournamentReportDto report = new TeamTournamentCalculator().calculate(tournament, List.of(home, away), List.of(
                teamProtocol(first, home, away, 420, 0, unit), teamProtocol(second, home, away, 50, 140, unit),
                teamProtocol(third, home, away, 0, 0, unit),
                new TournamentProtocolDto(incomplete, Map.of(teamEntry(incomplete, home.firstPair(), away.firstPair(), 1520), 30d), unit)));
        boolean mp = countType == CountType.MP;
        assertEquals(mp ? List.of(3, 3) : List.of(6, -6), report.standings().stream().map(TeamTournamentReportDto.Standing::points).toList());
        assertEquals(mp ? List.of(1, 1) : List.of(1, 2), report.standings().stream().map(TeamTournamentReportDto.Standing::rank).toList());
        Document document = read(creator.create(report));
        assertEquals("А <script>", document.selectFirst("#results tbody a").text());
        assertEquals(List.of("Место", "Команда", mp ? "MP" : "IMPs"), document.select("#results th").eachText());
        assertEquals(2, document.select("#results .team-roster").size());
        Element team = document.getElementById("team-" + home.id());
        assertTrue(team.select("th").eachText().containsAll(List.of("Opponent", "You", "Opp")));
        assertEquals(mp ? List.of("3", "3") : List.of("9", "3"), team.select("td a[href^=#match-]").eachText());
        assertEquals(List.of("7", "8", "9", "10"), document.select(".match-table a[href^=#board-]").eachText());
        assertEquals(List.of("—", "—"), document.select(".match-table tbody tr").getLast().select(".match-score").eachText());
        assertEquals(1, document.select("script").size());
        for (Element link : document.select("a[href]")) {
            assertNotNull(document.getElementById(link.attr("href").substring(1)));
        }
    }

    private TournamentProtocolDto teamProtocol(BoardDto board, TournamentTeamDto home, TournamentTeamDto away,
                                                int first, int second, String unit) {
        return new TournamentProtocolDto(board, Map.of(teamEntry(board, home.firstPair(), away.firstPair(), first), 5d,
                teamEntry(board, away.secondPair(), home.secondPair(), second), -5d), unit);
    }

    private BoardEntryDto teamEntry(BoardDto board, PairDto ns, PairDto ew, int points) {
        return new BoardEntryDto(UUID.randomUUID(), board, ns, ew, ns.firstPlayer(), "4S", "N", "hK", 0, points);
    }

    @ParameterizedTest
    @ValueSource(strings = {"IMP", "MP"})
    public void personalReportContainsOnlyProvidedPlayedBoardsColoredContractsOpponentsAndPairTotals(String countType) throws Exception {
        var first = new BoardEntryDto(UUID.randomUUID(), new BoardDto(7, 7, "N", "-"), pair, pair, named, "4H", "N", "sK", 0, 420);
        var last = new BoardEntryDto(UUID.randomUUID(), new BoardDto(9, 9, "N", "-"), pair, pair, named, "3NT", "W", "cA", -1, 50);
        var tournament = new TournamentDto(UUID.randomUUID(), named.id(), List.of(named.id()), CountType.fromStandardName(countType).name(),
                null, null, "Персональные результаты", TournamentStatus.PRELIMINARY_RESULTS, false);
        List<PersonalTournamentResultsDto.BoardResult> rows = List.of(new PersonalTournamentResultsDto.BoardResult(first, PairSide.NS, pair, countType.equals("MP") ? 100d : 5d),
                new PersonalTournamentResultsDto.BoardResult(last, PairSide.EW, pair, countType.equals("MP") ? 50d : -3d));
        var rank = new PairTournamentResultDto(2, pair, countType.equals("MP") ? 75d : 2d, countType, 0);
        Document document = read(creator.create(new PersonalTournamentResultsDto(tournament, pair, rows, rank)));
        assertEquals("Иванова Анна — Петров Пётр", document.selectFirst("h2").text());
        Elements cells = document.select(".personal-table tbody tr");
        assertEquals(2, cells.size());
        assertEquals(List.of("7", "NS", "4♥ N", "♠K", "=", "+420", countType.equals("MP") ? "100.00" : "5.00",
                "Иванова Анна & Петров Пётр"), cells.getFirst().select("td").stream().map(org.jsoup.nodes.Element::text).toList());
        assertEquals("EW", cells.getLast().select("td").get(1).text());
        assertEquals("-1", cells.getLast().select("td").get(4).text());
        assertTrue(document.select(".personal-summary").text().contains(countType.equals("MP") ? "75.00" : "2.00"));
        assertEquals("2", document.select(".personal-summary dd").last().text());
        assertFalse(document.outerHtml().contains("@partner"));
        assertTrue(document.select("script, img, link").isEmpty());
        Document empty = read(creator.create(new PersonalTournamentResultsDto(tournament, pair, List.of(), null)));
        assertTrue(empty.select("tr").isEmpty());
        assertTrue(empty.text().contains("нет утверждённых результатов"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void openCardTricksAppearBelowTheDealAsTwoCompactTablesWithColoredSuits(boolean hasDeal) throws Exception {
        var values = new LinkedHashMap<String, DoubleDummyDto.TricksDto>();
        values.put("N", new DoubleDummyDto.TricksDto(4, 3, 2, 1, 0));
        values.put("S", new DoubleDummyDto.TricksDto(9, 8, 7, 6, 5));
        values.put("E", new DoubleDummyDto.TricksDto(0, 13, 12, 11, 10));
        values.put("W", new DoubleDummyDto.TricksDto(5, 4, 3, 2, 1));
        var deal = new thor.bridge_tournament.core.port.dto.board.DealDto(Map.of(
                "N", "AQ95.Q852.KQ4.Q4", "E", "KT4.J3.T9653.A97", "S", "876.AKT97.AJ8.J5", "W", "J32.64.72.KT8632"));
        var board = new BoardDto(1, 1, "N", "-", hasDeal ? deal : null, new DoubleDummyDto(values));
        Document document = read(creator.create(List.of(new TournamentProtocolDto(board, Map.of(), "IMP"))));
        assertEquals(2, document.select(".double-dummy-table").size());
        assertEquals(List.of("БК", "♠", "♥", "♦", "♣"), document.selectFirst(".double-dummy-table thead").select("th").eachText());
        assertEquals(List.of("N", "S", "E", "W"), document.select(".double-dummy tbody th").eachText());
        assertEquals(List.of("0", "1", "2", "3", "4"), document.select(".double-dummy tr[data-direction=N] td").eachText());
        assertEquals(20, document.select(".double-dummy td").size());
        for (String suit : List.of("spade", "heart", "diamond", "club")) assertEquals(2, document.select(".double-dummy ." + suit).size());
        assertEquals(hasDeal ? 1 : 0, document.select(".hands-grid + .double-dummy-title").size());
        assertTrue(document.selectFirst(".empty-protocol").text().contains("ещё не введены"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"N", "E", "S", "W"})
    public void displaysFourHandsAsACompassWithColoredSuitsEvenWithoutResults(String dealer) throws Exception {
        var deal = new thor.bridge_tournament.core.port.dto.board.DealDto(Map.of(
                "N", "AQ95.Q852.KQ4.Q4", "E", "KT4.J3.T9653.A97", "S", "876.AKT97.AJ8.J5", "W", "J32.64.72.KT8632"));
        Document document = read(creator.create(List.of(new TournamentProtocolDto(new BoardDto(1, 1, dealer, "-", deal), Map.of(), "MP"))));
        assertEquals(4, document.select(".hands-grid .hand").size());
        assertTrue(document.select(".hand strong").isEmpty(), "Side labels belong only in the central compass");
        assertEquals(16, document.select(".hand > div").size());
        assertEquals("AQ95", document.selectFirst(".hand-n div").text().substring(2));
        assertTrue(document.selectFirst(".hand-e").text().contains("109653"));
        for (String suit : List.of("spade", "heart", "diamond", "club")) assertEquals(4, document.select(".hand ." + suit).size());
        assertEquals(List.of("N", "W 1 E", "S"), document.select(".hand-center > div").eachText());
        assertEquals(List.of(dealer), document.select(".hand-center strong u").eachText());
        assertTrue(document.selectFirst(".empty-protocol").text().contains("ещё не введены"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void protocolPreservesTheOrderProvidedByTheBackend(boolean tournament) throws Exception {
        var board = new BoardDto(1, 1, "N", "-");
        var first = new BoardEntryDto(new UUID(0, 2), board, null, null, named, "4S", "N", "cK", 1, 450);
        var last = new BoardEntryDto(new UUID(0, 1), board, null, null, username, "4S", "N", "cK", -1, -50);
        var protocol = new LinkedHashMap<BoardEntryDto, Double>();
        protocol.put(first, 10d);
        protocol.put(last, -10d);
        Document document = read(tournament ? creator.create(List.of(new TournamentProtocolDto(board, protocol, "IMP")))
                : creator.create(protocol, "IMP"));
        assertEquals(List.of("10.00", "-10.00"), document.select("tr:has(td)").stream()
                .map(row -> row.select("td").get(5).text()).toList());
    }

    @Test
    public void draftEntryNeverAppearsInHtmlProtocol() throws Exception {
        var writer = new UserDto(UUID.randomUUID(), null, "Анна", "Иванова", 5d);
        var draft = new BoardEntryDto(UUID.randomUUID(), new BoardDto(7, 7, "N", "-"), null, null, writer,
                "7NT", "N", "cK", 0, 1520, thor.bridge_tournament.core.domain.board.BoardEntryStatus.DRAFT, 1);
        Document document = read(creator.create(Map.of(draft, 100d), "MP"));
        assertTrue(document.select("td").isEmpty());
        assertFalse(document.text().contains("7NT"));
    }

    private final HtmlProtocolCreator creator = new HtmlProtocolCreator();
    private final List<File> files = new ArrayList<>();
    private final UserDto named = new UserDto(UUID.randomUUID(), null, "Анна", "Иванова", 2d);
    private final UserDto username = new UserDto(UUID.randomUUID(), "@partner", "Пётр", "Петров", 3d);
    private final PairDto pair = new PairDto(UUID.randomUUID(), named, username);

    @AfterEach
    public void deleteReports() throws Exception {
        for (File file : files) {
            Files.deleteIfExists(file.toPath());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"IMP", "MP"})
    public void allBoardsAppearInOrderWithMetadataAndEmptyProtocols(String countType) throws Exception {
        var played = new BoardDto(107, 7, "N", "ALL");
        var empty = new BoardDto(102, 2, "E", "NS");
        var entry = new BoardEntryDto(UUID.randomUUID(), played, pair, null, username, "4S", "N", "CK", 1, 450);
        Document document = read(creator.create(List.of(
                new TournamentProtocolDto(played, Map.of(entry, 62.5), countType),
                new TournamentProtocolDto(empty, Map.of(), countType))));
        Elements cards = document.select(".board-card");
        assertEquals(List.of("Сдача 2", "Сдача 7"), cards.select("h2").eachText());
        assertEquals(List.of("102", "E", "NS", countType.equals("MP") ? "MP (%)" : "IMP"),
                cards.getFirst().select("dd").eachText());
        assertTrue(cards.getFirst().text().contains("ещё не введены"));
        assertEquals(List.of("107", "N", "Все", countType.equals("MP") ? "MP (%)" : "IMP"),
                cards.getLast().select("dd").eachText());
        assertEquals(List.of("4♠", "N", "♣K", "+1", "450", "62.50", "Иванова Анна & Петров Пётр", "", "Петров Пётр"),
                cards.getLast().select("td").stream().map(org.jsoup.nodes.Element::text).toList());
        assertEquals("UTF-8", document.selectFirst("meta[charset]").attr("charset"));
        assertNotNull(document.selectFirst("meta[name=viewport]"));
        assertFalse(document.outerHtml().contains("@partner"));
        assertTrue(document.select("script, link, img").isEmpty(), "Report must be standalone");
    }

    @Test
    public void standalonePassProtocolSupportsAbsentPairsDeclarerAndLead() throws Exception {
        var board = new BoardDto(1, 1, "N", "NO_ONE");
        var author = new UserDto(UUID.randomUUID(), "@partner", null, null, 3d);
        var entry = new BoardEntryDto(UUID.randomUUID(), board, null, null, author, "pass", null, null, 0, 0);
        Document document = read(creator.create(Map.of(entry, -1.25), "IMP"));
        assertEquals(List.of("PASS", "", "", "=", "0", "-1.25", "", "", "Пользователь без имени"),
                document.select("td").stream().map(org.jsoup.nodes.Element::text).toList());
        assertTrue(document.select("dd").eachText().contains("Никто"));
    }

    @ParameterizedTest
    @CsvSource({"S,spade,black,♠", "H,heart,red,♥", "D,diamond,#ff8c00,♦", "C,club,gray,♣"})
    public void suitsAreColoredInContractAndLeadAndMadeContractUsesEquals(String suit, String cssClass, String color, String symbol) throws Exception {
        var entry = new BoardEntryDto(UUID.randomUUID(), new BoardDto(1, 1, "N", "NO_ONE"), pair, null, named,
                "2" + suit, "N", suit + "10", 0, 110);
        Document document = read(creator.create(Map.of(entry, 0d), "IMP"));
        Elements cells = document.select("td");
        assertEquals("2" + symbol, cells.get(0).text());
        assertEquals(symbol + "10", cells.get(2).text());
        assertEquals(2, document.select("span." + cssClass).size());
        assertTrue(document.selectFirst("style").data().contains("." + cssClass + " { color: " + color + "; }"));
        assertEquals("=", cells.get(3).text());
    }

    @ParameterizedTest
    @ValueSource(strings = {"IMP", "MP"})
    public void resultsContainTournamentInformationRankedPlayersAndEscapedUserText(String countType) throws Exception {
        var unsafe = new UserDto(UUID.randomUUID(), "evil", "<script>alert(1)</script>", "Игрок", 2d);
        var rankedPair = new PairDto(UUID.randomUUID(), unsafe, named);
        var tournament = new TournamentDto(UUID.randomUUID(), named.id(), List.of(named.id()),
                CountType.fromStandardName(countType).name(), 16, 8, "<img src=x onerror=alert(1)>", TournamentStatus.FINISHED, true);
        Document document = read(creator.create(new TournamentResultsDto(tournament,
                List.of(new PairTournamentResultDto(1, rankedPair, 62.5, countType, 4)))));
        assertEquals(tournament.name(), document.selectFirst("h2").text());
        assertEquals(List.of("Завершён", "С движением", countType.equals("MP") ? "MP (%)" : "IMP", "16", "8"), document.select("dd").eachText());
        assertEquals(List.of("Место", "Пара", countType.equals("MP") ? "MP (%)" : "IMP", "МБ"), document.select("th").eachText());
        assertEquals(List.of("1", "Игрок <script>alert(1)</script> — Иванова Анна", "62.50", "4"), document.select("td").eachText());
        assertTrue(document.select("script, img").isEmpty(), "User text must not become executable HTML");
    }

    @Test
    public void resultsWithoutMovementOmitUnsetCounts() throws Exception {
        var tournament = new TournamentDto(UUID.randomUUID(), named.id(), List.of(named.id()), "MP", null, null,
                "Свободная игра", TournamentStatus.FINISHED, false);
        Document document = read(creator.create(new TournamentResultsDto(tournament, List.of())));
        assertEquals(List.of("Состояние", "Движение", "Подсчёт"), document.select("dt").eachText());
        assertEquals(List.of("Завершён", "Без движения", "MP (%)"), document.select("dd").eachText());
    }

    @Test
    public void zeroMasterPointsLeaveAnEmptyCellWithoutHidingZeroTournamentScore() throws Exception {
        var tournament = new TournamentDto(UUID.randomUUID(), named.id(), List.of(named.id()), CountType.MEDIAN_IMPS.name(), 18, null,
                "Мастерские баллы", TournamentStatus.FINISHED, false);
        Document document = read(creator.create(new TournamentResultsDto(tournament,
                List.of(new PairTournamentResultDto(5, pair, 0d, "IMP", 0)))));
        Elements cells = document.select("tr").getLast().select("td");
        assertEquals(4, cells.size());
        assertEquals("0.00", cells.get(2).text());
        assertEquals("", cells.get(3).text());
    }

    private Document read(File file) throws Exception {
        files.add(file);
        return Jsoup.parse(file, "UTF-8");
    }
}
