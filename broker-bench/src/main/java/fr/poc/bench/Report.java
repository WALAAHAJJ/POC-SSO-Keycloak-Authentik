package fr.poc.bench;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** resultats.csv (une ligne par mesure) puis RAPPORT.md (médiane des répétitions, côte à côte). */
final class Report {

    private static final String[][] COLUMNS = {
            {"publies_par_s", "Publiés/s"},
            {"consommes_par_s", "Consommés/s"},
            {"mo_consommes_par_s", "Mo/s consommés"},
            {"latence_p50_ms", "Latence p50 (ms)"},
            {"latence_p95_ms", "Latence p95 (ms)"},
            {"latence_p99_ms", "Latence p99 (ms)"},
            {"confirmation_p99_ms", "Confirmation p99 (ms)"},
            {"echecs_envoi", "Échecs d'envoi"},
            {"perdus", "Perdus"},
            {"doublons", "Doublons"},
            {"interruption_max_s", "Interruption max (s)"},
            {"redemarrage_s", "Redémarrage (s)"},
            {"cpu_broker_pct", "CPU broker (%)"},
            {"memoire_broker_max_mo", "Mémoire max (Mo)"},
    };

    static void append(Path csv, Map<String, String> row) throws IOException {
        if (!Files.exists(csv)) {
            Files.writeString(csv, String.join(";", row.keySet()) + "\n", StandardCharsets.UTF_8);
        }
        Files.writeString(csv, String.join(";", row.values()) + "\n", StandardCharsets.UTF_8,
                StandardOpenOption.APPEND);
    }

    static void write(Path csv, Path markdown) throws IOException {
        List<String> lines = Files.readAllLines(csv, StandardCharsets.UTF_8);
        String[] header = lines.get(0).split(";");
        // scénario -> broker -> mesures
        Map<String, Map<String, List<Map<String, String>>>> data = new LinkedHashMap<>();
        for (String line : lines.subList(1, lines.size())) {
            String[] cells = line.split(";", -1);
            Map<String, String> row = new LinkedHashMap<>();
            for (int i = 0; i < header.length; i++) {
                row.put(header[i], cells[i]);
            }
            data.computeIfAbsent(row.get("scenario"), k -> new LinkedHashMap<>())
                    .computeIfAbsent(row.get("broker"), k -> new ArrayList<>())
                    .add(row);
        }

        StringBuilder out = new StringBuilder("# Comparatif Kafka / RabbitMQ\n\n")
                .append("Médiane des répétitions. Pour les échecs, pertes et doublons : total des répétitions.\n");
        data.forEach((scenario, brokers) -> {
            out.append("\n## ").append(scenario).append("\n\n| Mesure |");
            brokers.forEach((b, rows) -> out.append(' ').append(b).append(" (").append(rows.size()).append("x) |"));
            out.append("\n|---|").append("---|".repeat(brokers.size())).append('\n');
            for (String[] column : COLUMNS) {
                boolean sum = List.of("echecs_envoi", "perdus", "doublons").contains(column[0]);
                List<String> cells = brokers.values().stream().map(rows -> aggregate(rows, column[0], sum)).toList();
                if (cells.stream().allMatch(String::isEmpty)) {
                    continue;
                }
                out.append("| ").append(column[1]).append(" |");
                cells.forEach(c -> out.append(' ').append(c.isEmpty() ? "n/d" : c).append(" |"));
                out.append('\n');
            }
        });
        Files.writeString(markdown, out, StandardCharsets.UTF_8);
    }

    private static String aggregate(List<Map<String, String>> rows, String key, boolean sum) {
        double[] values = rows.stream().map(r -> r.getOrDefault(key, ""))
                .filter(v -> !v.isEmpty()).mapToDouble(Double::parseDouble).toArray();
        if (values.length == 0) {
            return "";
        }
        if (sum) {
            return String.valueOf((long) Arrays.stream(values).sum());
        }
        Arrays.sort(values);
        int n = values.length;
        double median = n % 2 == 1 ? values[n / 2] : (values[n / 2 - 1] + values[n / 2]) / 2;
        return Runner.num(median);
    }

    private Report() {
    }
}
