package aisdlc.evals.build;

import aisdlc.core.Json;
import aisdlc.evals.CostReader;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The cost of the model runs, added up from the CLI's usage files. The script keeps one entry for each run in
 * {@code runs.json}: its name, skill, exit code, time, and the paths of the usage file and the JSONL output. A run's
 * figures come from its usage file, or from its JSONL when the usage file is missing; they are never counted twice.
 */
final class BuildCost {

    private BuildCost() {
    }

    /** One line of the cost table. */
    record Row(String name, String skill, Integer exitCode, Boolean timedOut, Double seconds, Double premiumRequests,
               Long inputTokens, Long outputTokens, List<String> models, String source, List<String> notes) {
    }

    /** Everything for the report. */
    record Summary(List<Row> rows, Double premiumRequests, Long inputTokens, Long outputTokens, List<String> notes,
                   int runs, int failedRuns) {

        Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("runs", runs);
            m.put("failedRuns", failedRuns);
            m.put("premiumRequests", premiumRequests);
            m.put("inputTokens", inputTokens);
            m.put("outputTokens", outputTokens);
            List<Object> list = new ArrayList<>();
            for (Row r : rows) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("name", r.name());
                o.put("skill", r.skill());
                o.put("exitCode", r.exitCode());
                o.put("timedOut", r.timedOut());
                o.put("seconds", r.seconds());
                o.put("premiumRequests", r.premiumRequests());
                o.put("inputTokens", r.inputTokens());
                o.put("outputTokens", r.outputTokens());
                o.put("models", r.models());
                o.put("source", r.source());
                o.put("notes", r.notes());
                list.add(o);
            }
            m.put("rows", list);
            m.put("notes", notes);
            return m;
        }
    }

    /** Null when there is nothing to read. */
    static Summary read(Path runsJson, List<Path> usage) {
        List<Row> rows = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        int failed = 0;
        if (runsJson != null) {
            if (!Files.isRegularFile(runsJson)) {
                notes.add("runs.json not found: " + runsJson.getFileName());
            } else {
                JsonNode root = Json.readTree(runsJson);
                Path base = runsJson.toAbsolutePath().getParent();
                for (JsonNode r : root.path("runs")) {
                    Path usageFile = resolve(base, r.path("usageFile").asText(""));
                    Path outputFile = resolve(base, r.path("outputFile").asText(""));
                    Path source = usageFile != null && Files.isRegularFile(usageFile) ? usageFile : outputFile;
                    Integer exit = r.has("exitCode") && r.get("exitCode").isNumber() ? r.get("exitCode").asInt() : null;
                    Boolean timedOut = r.has("timedOut") ? r.get("timedOut").asBoolean() : null;
                    if ((exit != null && exit != 0) || Boolean.TRUE.equals(timedOut)) {
                        failed++;
                    }
                    rows.add(row(r.path("name").asText("?"), r.path("skill").asText(""), exit, timedOut,
                            r.has("seconds") && r.get("seconds").isNumber() ? r.get("seconds").asDouble() : null, source));
                }
            }
        }
        for (Path u : usage) {
            rows.add(row(u.getFileName().toString(), "", null, null, null, u));
        }
        if (rows.isEmpty()) {
            return notes.isEmpty() ? null : new Summary(rows, null, null, null, notes, 0, 0);
        }
        Double premium = null;
        Long in = null;
        Long out = null;
        for (Row r : rows) {
            if (r.premiumRequests() != null) {
                premium = (premium == null ? 0.0 : premium) + r.premiumRequests();
            }
            if (r.inputTokens() != null) {
                in = (in == null ? 0L : in) + r.inputTokens();
            }
            if (r.outputTokens() != null) {
                out = (out == null ? 0L : out) + r.outputTokens();
            }
        }
        return new Summary(rows, premium, in, out, notes, rows.size(), failed);
    }

    private static Path resolve(Path base, String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        Path p = Path.of(name);
        return p.isAbsolute() || base == null ? p : base.resolve(p);
    }

    private static Row row(String name, String skill, Integer exit, Boolean timedOut, Double seconds, Path source) {
        if (source == null || !Files.isRegularFile(source)) {
            return new Row(name, skill, exit, timedOut, seconds, null, null, null, List.of(), "none",
                    List.of("no usage or output file for this run"));
        }
        CostReader.Cost c = CostReader.read(List.of(source));
        return new Row(name, skill, exit, timedOut, seconds, c.premiumRequests(), c.inputTokens(), c.outputTokens(),
                c.models(), source.getFileName().toString(), c.notes());
    }
}
