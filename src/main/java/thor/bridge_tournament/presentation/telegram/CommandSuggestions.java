package thor.bridge_tournament.presentation.telegram;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

public final class CommandSuggestions {
    private CommandSuggestions() {}

    public static List<String> find(String input, List<String> commands) {
        String name = input.strip().replaceFirst("^/", "").split("\\s+", 2)[0].split("@", 2)[0].toLowerCase(Locale.ROOT);
        if (name.isEmpty()) {
            return List.of();
        }
        int limit = name.length() <= 5 ? 1 : 2;
        return commands.stream().map(command -> command.toLowerCase(Locale.ROOT)).distinct()
                .filter(command -> Math.abs(command.length() - name.length()) <= limit)
                .map(command -> new Candidate(command, distance(name, command)))
                .filter(candidate -> candidate.distance() > 0 && candidate.distance() <= limit)
                .sorted(Comparator.comparingInt(Candidate::distance).thenComparing(Candidate::name))
                .limit(3).map(Candidate::name).toList();
    }

    private record Candidate(String name, int distance) {}

    private static int distance(String first, String second) {
        int maximum = first.length() + second.length();
        int[][] distances = new int[first.length() + 2][second.length() + 2];
        distances[0][0] = maximum;
        for (int row = 0; row <= first.length(); row++) {
            distances[row + 1][0] = maximum;
            distances[row + 1][1] = row;
        }
        for (int column = 0; column <= second.length(); column++) {
            distances[0][column + 1] = maximum;
            distances[1][column + 1] = column;
        }
        var lastRows = new HashMap<Character, Integer>();
        for (int row = 1; row <= first.length(); row++) {
            int lastMatchingColumn = 0;
            for (int column = 1; column <= second.length(); column++) {
                int matchingRow = lastRows.getOrDefault(second.charAt(column - 1), 0);
                int matchingColumn = lastMatchingColumn;
                int cost = 1;
                if (first.charAt(row - 1) == second.charAt(column - 1)) {
                    cost = 0;
                    lastMatchingColumn = column;
                }
                int transposition = distances[matchingRow][matchingColumn]
                        + (row - matchingRow - 1) + 1 + (column - matchingColumn - 1);
                distances[row + 1][column + 1] = Math.min(
                        Math.min(distances[row][column] + cost, distances[row + 1][column] + 1),
                        Math.min(distances[row][column + 1] + 1, transposition));
            }
            lastRows.put(first.charAt(row - 1), row);
        }
        return distances[first.length() + 1][second.length() + 1];
    }
}
