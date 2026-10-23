package thor.bridge_tournament.presentation.html;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;
import thor.bridge_tournament.core.port.dto.tournament_result.PairTournamentResultDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentResultsDto;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class HtmlProtocolCreatorTests {
    @Test
    void draftEntryNeverAppearsInHtmlProtocol() throws Exception {
        var writer = new UserDto(UUID.randomUUID(), null, "Анна", "Иванова", 5d);
        var draft = new BoardEntryDto(UUID.randomUUID(), new BoardDto(7, 7, "N", "-"), null, null, writer,
                "7NT", "N", "cK", 0, 1520, thor.bridge_tournament.core.domain.board.BoardEntryStatus.DRAFT, 1);
        var document = read(creator.create(Map.of(draft, 100d), "MP"));
        assertTrue(document.select("td").isEmpty());
        assertFalse(document.text().contains("7NT"));
    }

    private final HtmlProtocolCreator creator = new HtmlProtocolCreator();
    private final List<File> files = new ArrayList<>();
    private final UserDto named = new UserDto(UUID.randomUUID(), null, "Анна", "Иванова", 2d);
    private final UserDto username = new UserDto(UUID.randomUUID(), "@partner", "Пётр", "Петров", 3d);
    private final PairDto pair = new PairDto(UUID.randomUUID(), named, username);

    @AfterEach
    void deleteReports() throws Exception {
        for (var file : files) {
            Files.deleteIfExists(file.toPath());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"IMP", "MP"})
    void allBoardsAppearInOrderWithMetadataAndEmptyProtocols(String countType) throws Exception {
        var played = new BoardDto(107, 7, "N", "ALL");
        var empty = new BoardDto(102, 2, "E", "NS");
        var entry = new BoardEntryDto(UUID.randomUUID(), played, pair, null, username, "4S", "N", "CK", 1, 450);
        var document = read(creator.create(List.of(
                new TournamentProtocolDto(played, Map.of(entry, 62.5), countType),
                new TournamentProtocolDto(empty, Map.of(), countType))));
        var cards = document.select(".board-card");
        assertEquals(List.of("Сдача 2", "Сдача 7"), cards.select("h2").eachText());
        assertEquals(List.of("102", "E", "NS", countType.equals("MP") ? "MP (%)" : "IMP"),
                cards.getFirst().select("dd").eachText());
        assertTrue(cards.getFirst().text().contains("ещё не введены"));
        assertEquals(List.of("107", "N", "Все (NS / EW)", countType.equals("MP") ? "MP (%)" : "IMP"),
                cards.getLast().select("dd").eachText());
        assertEquals(List.of("4♠", "N", "♣K", "+1", "450", "62.50", "Иванова Анна & Петров Пётр (@partner)", "", "Петров Пётр (@partner)"),
                cards.getLast().select("td").stream().map(org.jsoup.nodes.Element::text).toList());
        assertEquals("UTF-8", document.selectFirst("meta[charset]").attr("charset"));
        assertNotNull(document.selectFirst("meta[name=viewport]"));
        assertTrue(document.select("script, link, img").isEmpty(), "Report must be standalone");
    }

    @Test
    void standalonePassProtocolSupportsAbsentPairsDeclarerAndLead() throws Exception {
        var board = new BoardDto(1, 1, "N", "NO_ONE");
        var author = new UserDto(UUID.randomUUID(), "@partner", null, null, 3d);
        var entry = new BoardEntryDto(UUID.randomUUID(), board, null, null, author, "pass", null, null, 0, 0);
        var document = read(creator.create(Map.of(entry, -1.25), "IMP"));
        assertEquals(List.of("PASS", "", "", "0", "0", "-1.25", "", "", "@partner"),
                document.select("td").stream().map(org.jsoup.nodes.Element::text).toList());
        assertTrue(document.select("dd").eachText().contains("Никто"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"IMP", "MP"})
    void resultsContainTournamentInformationRankedPlayersAndEscapedUserText(String countType) throws Exception {
        var unsafe = new UserDto(UUID.randomUUID(), "evil", "<script>alert(1)</script>", "Игрок", 2d);
        var rankedPair = new PairDto(UUID.randomUUID(), unsafe, named);
        var tournament = new TournamentDto(UUID.randomUUID(), named.id(), List.of(named.id()),
                CountType.fromStandardName(countType).name(), 16, 8, "<img src=x onerror=alert(1)>", TournamentStatus.FINISHED, true);
        var document = read(creator.create(new TournamentResultsDto(tournament,
                List.of(new PairTournamentResultDto(1, rankedPair, 62.5, countType, 4)))));
        assertEquals(tournament.name(), document.selectFirst("h2").text());
        assertEquals(List.of("Завершён", "С движением", countType.equals("MP") ? "MP (%)" : "IMP", "16", "8"), document.select("dd").eachText());
        assertEquals(List.of("Место", "Пара", countType.equals("MP") ? "MP (%)" : "IMP", "МБ"), document.select("th").eachText());
        assertEquals(List.of("1", "Игрок <script>alert(1)</script> (@evil) — Иванова Анна", "62.50", "4"), document.select("td").eachText());
        assertTrue(document.select("script, img").isEmpty(), "User text must not become executable HTML");
    }

    @Test
    void emptyReportsExplainMissingResultsAndUnknownRounds() throws Exception {
        var tournament = new TournamentDto(UUID.randomUUID(), named.id(), List.of(named.id()), "MP", 8, null, " ", TournamentStatus.CREATED, true);
        var report = read(creator.create(new TournamentResultsDto(tournament, List.of())));
        assertEquals("Турнир", report.selectFirst("h2").text());
        assertTrue(report.text().contains("По регламенту"));
        assertTrue(report.text().contains("Результаты ещё не введены"));
        assertTrue(report.select("table").isEmpty());
        assertTrue(read(creator.create(List.of())).text().contains("В турнире пока нет сдач"));
    }

    @Test
    void resultsWithoutMovementDisplayOptionalCountsWithoutLiteralNull() throws Exception {
        var tournament = new TournamentDto(UUID.randomUUID(), named.id(), List.of(named.id()), "MP", null, null,
                "Свободная игра", TournamentStatus.FINISHED, false);
        var document = read(creator.create(new TournamentResultsDto(tournament, List.of())));
        assertEquals(List.of("Завершён", "Без движения", "MP (%)", "Не задано", "Не задано"), document.select("dd").eachText());
    }

    @Test
    void zeroMasterPointsLeaveAnEmptyCellWithoutHidingZeroTournamentScore() throws Exception {
        var tournament = new TournamentDto(UUID.randomUUID(), named.id(), List.of(named.id()), CountType.MEDIAN_IMPS.name(), 18, null,
                "Мастерские баллы", TournamentStatus.FINISHED, false);
        var document = read(creator.create(new TournamentResultsDto(tournament,
                List.of(new PairTournamentResultDto(5, pair, 0d, "IMP", 0)))));
        var cells = document.select("tr").getLast().select("td");
        assertEquals(4, cells.size());
        assertEquals("0.00", cells.get(2).text());
        assertEquals("", cells.get(3).text());
    }

    @Test
    void separateCallsProduceIndependentFilesWithoutOverwritingPreviousReport() throws Exception {
        var first = creator.create(List.of(new TournamentProtocolDto(new BoardDto(1, 1, "N", "NO_ONE"), Map.of(), "IMP")));
        var firstDocument = read(first);
        var second = creator.create(List.of(new TournamentProtocolDto(new BoardDto(2, 2, "E", "NS"), Map.of(), "MP")));
        var secondDocument = read(second);
        assertNotEquals(first.toPath(), second.toPath());
        assertEquals("Сдача 1", firstDocument.selectFirst("h2").text());
        assertEquals("Сдача 2", secondDocument.selectFirst("h2").text());
        assertEquals("Сдача 1", Jsoup.parse(first, "UTF-8").selectFirst("h2").text());
    }

    private Document read(File file) throws Exception {
        files.add(file);
        return Jsoup.parse(file, "UTF-8");
    }
}
