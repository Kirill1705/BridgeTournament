package thor.bridge_tournament.infrastructure;

import thor.bridge_tournament.core.domain.board.Direction;
import thor.bridge_tournament.core.domain.board.DoubleDummyTable;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.mapping.DoubleDummyMapper;
import thor.bridge_tournament.core.port.dto.board.DoubleDummyDto;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.regex.Matcher;

/** Accumulates the optional encodings, rejecting disagreement instead of choosing one silently. */
public final class PbnDoubleDummyReader {
    private static final List<String> DENOMINATIONS = List.of("C", "D", "H", "S", "NT");
    private static final Pattern ELEMENT = Pattern.compile("\"((?:\\\\.|[^\"\\\\])*)\"|(\\S+)");
    private final int[][] tricks = new int[4][5];

    public PbnDoubleDummyReader() {
        for (int[] row : tricks) Arrays.fill(row, -1);
    }

    public void read(String tag, String value, String section) {
        if (unknown(value)) return;
        switch (tag) {
            case "ABILITY" -> {
                for (String hand : value.split("\\s+")) {
                    if (hand.length() != 7 || hand.charAt(1) != ':') {
                        throw new DomainValidationException("Некорректная таблица Ability в PBN");
                    }
                    compactSide(direction(hand.substring(0, 1)), hand.substring(2));
                }
            }
            case "DOUBLEDUMMYTRICKS" -> {
                if (value.length() != 20) throw new DomainValidationException("DoubleDummyTricks должен содержать 20 чисел");
                List<Direction> sides = List.of(Direction.N, Direction.S, Direction.E, Direction.W);
                for (int i = 0; i < sides.size(); i++) compactSide(sides.get(i), value.substring(i * 5, i * 5 + 5));
            }
            case "OPTIMUMRESULTTABLE" -> table(value, section);
            default -> throw new IllegalArgumentException("Unsupported table: " + tag);
        }
    }

    private void compactSide(Direction side, String encoded) {
        // Both compact variants use NT, S, H, D, C; the model uses C, D, H, S, NT.
        for (int i = 0; i < 5; i++) put(side, i, Character.digit(encoded.charAt(4 - i), 16));
    }

    private void table(String header, String section) {
        List<String> columns = Arrays.stream(header.split(";", -1)).map(column -> column.strip().replaceFirst("^[+-]", "")
                .split("\\\\", 2)[0].toLowerCase(Locale.ROOT)).toList();
        int declarer = columns.indexOf("declarer");
        int denomination = columns.indexOf("denomination");
        int result = columns.indexOf("result");
        if (declarer < 0 || denomination < 0 || result < 0) return;
        var elements = new ArrayList<String>();
        Matcher matcher = ELEMENT.matcher(section);
        while (matcher.find()) elements.add(matcher.group(1) == null ? matcher.group(2) : matcher.group(1));
        if (elements.size() % columns.size() == 1 && elements.getLast().equals("*")) elements.removeLast();
        if (elements.size() % columns.size() != 0) {
            throw new DomainValidationException("Неполная строка OptimumResultTable в PBN");
        }
        for (int offset = 0; offset < elements.size(); offset += columns.size()) {
            String side = elements.get(offset + declarer);
            String strain = elements.get(offset + denomination).toUpperCase(Locale.ROOT);
            String count = elements.get(offset + result);
            if (unknown(side) || unknown(strain) || unknown(count)) continue;
            if (strain.equals("N")) strain = "NT";
            int index = DENOMINATIONS.indexOf(strain);
            if (index < 0) throw new DomainValidationException("Некорректное наименование в OptimumResultTable: " + strain);
            try {
                put(direction(side), index, Integer.parseInt(count));
            } catch (NumberFormatException error) {
                throw new DomainValidationException("Некорректное количество взяток в OptimumResultTable: " + count);
            }
        }
    }

    private boolean unknown(String value) {
        return value.isBlank() || value.equals("?") || value.equals("-");
    }

    private Direction direction(String side) {
        try {
            return Direction.valueOf(side.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException error) {
            throw new DomainValidationException("Некорректная сторона в таблице взяток: " + side);
        }
    }

    private void put(Direction side, int denomination, int value) {
        if (value < 0 || value > 13) throw new DomainValidationException("Количество взяток должно быть от 0 до 13");
        int previous = tricks[side.ordinal()][denomination];
        if (previous >= 0 && previous != value) throw new DomainValidationException("В PBN указаны противоречивые таблицы взяток");
        tricks[side.ordinal()][denomination] = value;
    }

    public DoubleDummyDto toDto() {
        if (Arrays.stream(tricks).flatMapToInt(Arrays::stream).anyMatch(value -> value < 0)) return null;
        var values = new EnumMap<Direction, DoubleDummyTable.Tricks>(Direction.class);
        for (Direction side : Direction.values()) {
            int[] row = tricks[side.ordinal()];
            values.put(side, new DoubleDummyTable.Tricks(row[0], row[1], row[2], row[3], row[4]));
        }
        return DoubleDummyMapper.toDto(new DoubleDummyTable(values));
    }
}
