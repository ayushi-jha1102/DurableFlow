package io.durableflow.aieval.score;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Scores human-labeled {@code failure-analysis.csv}. Refuses to run if any {@code correct} cell is blank.
 */
public final class FailureAnalysisScorer {

    public record CategoryAccuracy(int total, int correct, double accuracy) {
    }

    public record ScoreSummary(
            int totalCount,
            int correctCount,
            double accuracy,
            Map<String, CategoryAccuracy> byCategory,
            Double llmJudgeAccuracy
    ) {
    }

    public ScoreSummary score(Path csvPath, boolean includeLlmJudge) {
        List<String> lines;
        try {
            lines = Files.readAllLines(csvPath);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read CSV: " + csvPath, e);
        }
        if (lines.size() <= 1) {
            throw new IllegalArgumentException("CSV has no scenario rows: " + csvPath);
        }

        List<String> headers = parseCsvLine(lines.getFirst());
        int idIdx = headers.indexOf("scenarioId");
        int catIdx = headers.indexOf("category");
        int correctIdx = headers.indexOf("correct");
        int judgeIdx = headers.indexOf("llmJudge");
        if (catIdx < 0 || correctIdx < 0) {
            throw new IllegalArgumentException("CSV missing required 'category' or 'correct' column");
        }

        int total = 0;
        int correct = 0;
        int judgeTotal = 0;
        int judgeCorrect = 0;
        Map<String, int[]> catCounts = new LinkedHashMap<>();

        for (int i = 1; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.isBlank()) {
                continue;
            }
            List<String> cols = parseCsvLine(line);
            String scenarioId = (idIdx >= 0 && idIdx < cols.size()) ? cols.get(idIdx) : ("row-" + i);
            String category = catIdx < cols.size() ? cols.get(catIdx) : "unknown";
            String cell = correctIdx < cols.size() ? cols.get(correctIdx).trim().toLowerCase() : "";

            if (cell.isEmpty()) {
                throw new IllegalStateException(
                        "Unscored 'correct' cell for scenario '" + scenarioId + "' at line " + (i + 1)
                                + ". Label every row 'yes' or 'no' before scoring.");
            }
            boolean isCorrect = switch (cell) {
                case "yes", "true", "1" -> true;
                case "no", "false", "0" -> false;
                default -> throw new IllegalArgumentException(
                        "Invalid 'correct' value '" + cell + "' for scenario '" + scenarioId + "'");
            };

            total++;
            if (isCorrect) {
                correct++;
            }
            int[] cc = catCounts.computeIfAbsent(category, k -> new int[2]);
            cc[0]++;
            if (isCorrect) {
                cc[1]++;
            }

            if (includeLlmJudge && judgeIdx >= 0 && judgeIdx < cols.size()) {
                String jCell = cols.get(judgeIdx).trim().toLowerCase();
                if (!jCell.isEmpty()) {
                    judgeTotal++;
                    if ("yes".equals(jCell) || "true".equals(jCell) || "1".equals(jCell)) {
                        judgeCorrect++;
                    }
                }
            }
        }

        Map<String, CategoryAccuracy> byCategory = new LinkedHashMap<>();
        catCounts.forEach((cat, c) -> byCategory.put(
                cat, new CategoryAccuracy(c[0], c[1], c[0] == 0 ? 0.0 : (double) c[1] / c[0])));

        Double judgeAcc = (includeLlmJudge && judgeTotal > 0) ? (double) judgeCorrect / judgeTotal : null;
        return new ScoreSummary(total, correct, total == 0 ? 0.0 : (double) correct / total, byCategory, judgeAcc);
    }

    static List<String> parseCsvLine(String line) {
        List<String> cells = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (inQuotes) {
                if (ch == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    current.append('"');
                    i++;
                } else if (ch == '"') {
                    inQuotes = false;
                } else {
                    current.append(ch);
                }
            } else if (ch == '"') {
                inQuotes = true;
            } else if (ch == ',') {
                cells.add(current.toString());
                current.setLength(0);
            } else {
                current.append(ch);
            }
        }
        cells.add(current.toString());
        return cells;
    }
}
