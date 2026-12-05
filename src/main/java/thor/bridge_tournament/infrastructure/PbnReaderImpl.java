package thor.bridge_tournament.infrastructure;

import org.springframework.stereotype.Component;
import thor.bridge_tournament.core.domain.board.Deal;
import thor.bridge_tournament.core.domain.board.Direction;
import thor.bridge_tournament.core.domain.card.Hand;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.PbnBoardFormatException;
import thor.bridge_tournament.core.mapping.DealMapper;
import thor.bridge_tournament.core.port.dto.board.DealDto;
import thor.bridge_tournament.core.port.dto.board.BoardDetailsDto;
import thor.bridge_tournament.core.port.dto.board.DoubleDummyDto;
import thor.bridge_tournament.core.port.output.PbnReader;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.List;
import java.util.regex.MatchResult;

@Component
public class PbnReaderImpl implements PbnReader {
    private static final Pattern TAG = Pattern.compile("\\[(\\w+)\\s+\"((?:\\\\.|[^\"\\\\])*)\"\\s*]");

    @Override
    public Map<Integer, BoardDetailsDto> read(String content) {
        if (content == null || content.isBlank()) throw new DomainValidationException("PBN-файл пуст");
        var records = new LinkedHashMap<Integer, ParsedBoard>();
        String text = withoutComments(content);
        List<MatchResult> tags = TAG.matcher(text).results().toList();
        Integer board = null;
        for (int index = 0; index < tags.size(); index++) {
            MatchResult tagMatch = tags.get(index);
            String tag = tagMatch.group(1).toUpperCase(Locale.ROOT);
            String value = tagMatch.group(2).strip();
            if (tag.equals("BOARD")) {
                try {
                    board = Integer.valueOf(value);
                    if (board <= 0) throw new NumberFormatException();
                } catch (NumberFormatException error) {
                    throw new DomainValidationException("Некорректный номер сдачи в PBN: " + value);
                }
                records.computeIfAbsent(board, _ -> new ParsedBoard());
            } else if (java.util.Set.of("DEAL", "ABILITY", "DOUBLEDUMMYTRICKS", "OPTIMUMRESULTTABLE").contains(tag)) {
                if (board == null) throw new DomainValidationException("В PBN перед данными сдачи должен быть указан Board");
                try {
                    PbnReaderImpl.ParsedBoard record = records.get(board);
                    if (tag.equals("DEAL")) {
                        DealDto deal = parseDeal(value);
                        if (record.deal != null && !record.deal.equals(deal)) {
                            throw new DomainValidationException("В PBN указаны разные расклады для одного номера");
                        }
                        record.deal = deal;
                    } else {
                        int end = index + 1 < tags.size() ? tags.get(index + 1).start() : text.length();
                        record.analysis.read(tag, value, text.substring(tagMatch.end(), end));
                    }
                } catch (DomainValidationException error) {
                    throw new PbnBoardFormatException(board, error);
                }
            }
        }
        var deals = new LinkedHashMap<Integer, BoardDetailsDto>();
        records.forEach((number, record) -> {
            DoubleDummyDto analysis = record.analysis.toDto();
            if (record.deal != null || analysis != null) deals.put(number, new BoardDetailsDto(record.deal, analysis));
        });
        if (deals.isEmpty()) throw new DomainValidationException("В PBN не найдено полных раскладов или таблиц взяток с номером сдачи");
        return Map.copyOf(deals);
    }

    private static class ParsedBoard {
        private DealDto deal;
        private final PbnDoubleDummyReader analysis = new PbnDoubleDummyReader();
    }

    private DealDto parseDeal(String value) {
        if (value.length() < 3 || value.charAt(1) != ':' || "NESW".indexOf(Character.toUpperCase(value.charAt(0))) < 0) {
            throw new DomainValidationException("Расклад должен начинаться со стороны N:, E:, S: или W:");
        }
        Direction first = Direction.valueOf(value.substring(0, 1).toUpperCase(Locale.ROOT));
        String[] encoded = value.substring(2).strip().split("\\s+");
        if (encoded.length != 4) throw new DomainValidationException("Необходимы четыре полные руки по 13 карт");
        var hands = new EnumMap<Direction, Hand>(Direction.class);
        for (int i = 0; i < encoded.length; i++) {
            hands.put(Direction.values()[(first.ordinal() + i) % 4], Hand.fromPbn(encoded[i]));
        }
        return DealMapper.toDto(new Deal(hands));
    }

    private String withoutComments(String content) {
        var result = new StringBuilder();
        boolean quoted = false;
        boolean escaped = false;
        boolean lineComment = false;
        boolean blockComment = false;
        for (char character : content.toCharArray()) {
            if (lineComment) {
                if (character == '\n' || character == '\r') { lineComment = false; result.append(character); }
            } else if (blockComment) {
                if (character == '}') { blockComment = false; result.append(' '); }
            } else if (!quoted && (character == '%' || character == ';')) {
                lineComment = true;
            } else if (!quoted && character == '{') {
                blockComment = true;
            } else {
                result.append(character);
                if (character == '"' && !escaped) quoted = !quoted;
                escaped = character == '\\' && !escaped;
            }
        }
        if (blockComment || quoted) throw new DomainValidationException("В PBN не закрыта строка или комментарий");
        return result.toString();
    }
}
