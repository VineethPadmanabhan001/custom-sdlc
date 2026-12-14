package aisdlc.evals;

import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MappingIterator;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Reads cost figures from what the CLI printed with {@code --output-format json} (JSONL, one object per line) or
 * wrote with {@code --usage-output-file} (one JSON object). The exact field names on 1.0.96 are not documented, so the
 * reader is tolerant: it looks for known names anywhere in the objects and reports what it found. Fields it cannot
 * find are null; {@code eventTypes} shows what the output held so the reader can be adjusted after the first run.
 */
public final class CostReader {

    /** What was found. Null fields were not in the output. */
    public record Cost(List<String> files, int objectsRead, Double premiumRequests, Double aiCredits,
                       Long inputTokens, Long outputTokens, Long cacheReadTokens, Long cacheWriteTokens,
                       Long reasoningTokens, Long apiDurationMs, Long sessionDurationMs, List<String> models,
                       Map<String, Integer> eventTypes, String tokenSource, List<String> notes) {

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("files", files);
            m.put("objectsRead", objectsRead);
            m.put("premiumRequests", premiumRequests);
            m.put("aiCredits", aiCredits);
            m.put("models", models);
            m.put("inputTokens", inputTokens);
            m.put("outputTokens", outputTokens);
            m.put("cacheReadTokens", cacheReadTokens);
            m.put("cacheWriteTokens", cacheWriteTokens);
            m.put("reasoningTokens", reasoningTokens);
            m.put("tokenSource", tokenSource);
            m.put("apiDurationMs", apiDurationMs);
            m.put("sessionDurationMs", sessionDurationMs);
            m.put("eventTypes", eventTypes);
            m.put("notes", notes);
            return m;
        }
    }

    private CostReader() {
    }

    public static Cost read(List<Path> files) {
        List<String> names = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        List<JsonNode> objects = new ArrayList<>();
        for (Path f : files) {
            names.add(f.getFileName().toString());
            if (!Files.isRegularFile(f)) {
                notes.add("not found: " + f.getFileName());
                continue;
            }
            objects.addAll(parse(TextFiles.read(f), f.getFileName().toString(), notes));
        }
        return extract(names, objects, notes);
    }

    static List<JsonNode> parse(String text, String name, List<String> notes) {
        List<JsonNode> out = new ArrayList<>();
        int bad = 0;
        for (String line : text.split("\n")) {
            String t = line.trim();
            if (t.isEmpty()) {
                continue;
            }
            if (!t.startsWith("{")) {
                bad++;
                continue;
            }
            try {
                out.add(Json.mapper().readTree(t));
            } catch (IOException e) {
                bad++;
            }
        }
        if (out.isEmpty() && !text.isBlank()) {
            // Not JSONL: maybe one pretty-printed object, or several.
            try (MappingIterator<JsonNode> it = Json.mapper().readerFor(JsonNode.class).readValues(text)) {
                while (it.hasNext()) {
                    out.add(it.next());
                }
                bad = 0;
            } catch (IOException e) {
                notes.add(name + ": not JSON");
            }
        } else if (bad > 0) {
            notes.add(name + ": " + bad + " line(s) were not JSON and were skipped");
        }
        return out;
    }

    static Cost extract(List<String> files, List<JsonNode> objects, List<String> notes) {
        Acc acc = new Acc();
        for (JsonNode o : objects) {
            String type = o.path("type").asText(null);
            if (type != null) {
                acc.types.merge(type, 1, Integer::sum);
            }
            walk(o, null, acc);
        }
        Long in = null;
        Long out = null;
        Long cacheRead = null;
        Long cacheWrite = null;
        Long reasoning = null;
        String source = null;
        if (acc.metricsSeen) {
            in = acc.mIn;
            out = acc.mOut;
            cacheRead = acc.mCacheRead;
            cacheWrite = acc.mCacheWrite;
            reasoning = acc.mReasoning;
            source = "modelMetrics";
        } else if (acc.eventsSeen) {
            in = acc.eIn;
            out = acc.eOut;
            cacheRead = acc.eCacheRead;
            cacheWrite = acc.eCacheWrite;
            reasoning = acc.eReasoning;
            source = "usage events";
        } else if (acc.flatSeen) {
            in = acc.fIn;
            out = acc.fOut;
            source = "usage totals";
        }
        List<String> n = new ArrayList<>(notes);
        if (objects.isEmpty()) {
            n.add("no JSON objects were read");
        } else if (acc.premium == null && source == null && acc.credits == null) {
            n.add("no cost fields were found; see eventTypes for what the output held");
        }
        return new Cost(files, objects.size(), acc.premium, acc.credits, in, out, cacheRead, cacheWrite, reasoning,
                acc.apiMs, acc.sessionMs, new ArrayList<>(acc.models), new TreeMap<>(acc.types), source, n);
    }

    private static final class Acc {
        Double premium;
        Double credits;
        Long apiMs;
        Long sessionMs;
        final Set<String> models = new LinkedHashSet<>();
        final Map<String, Integer> types = new LinkedHashMap<>();
        boolean metricsSeen;
        boolean eventsSeen;
        boolean flatSeen;
        Long mIn;
        Long mOut;
        Long mCacheRead;
        Long mCacheWrite;
        Long mReasoning;
        Long eIn;
        Long eOut;
        Long eCacheRead;
        Long eCacheWrite;
        Long eReasoning;
        Long fIn;
        Long fOut;
    }

    private static String norm(String key) {
        return key.toLowerCase(Locale.ROOT).replace("_", "").replace("-", "");
    }

    private static Long add(Long a, JsonNode v) {
        if (v == null || !v.isNumber()) {
            return a;
        }
        return (a == null ? 0L : a) + v.asLong();
    }

    private static Double max(Double a, JsonNode v) {
        if (v == null || !v.isNumber()) {
            return a;
        }
        return a == null ? v.asDouble() : Math.max(a, v.asDouble());
    }

    private static Long maxLong(Long a, JsonNode v) {
        if (v == null || !v.isNumber()) {
            return a;
        }
        return a == null ? v.asLong() : Math.max(a, v.asLong());
    }

    private static JsonNode field(JsonNode o, String... names) {
        var it = o.fields();
        while (it.hasNext()) {
            var e = it.next();
            String k = norm(e.getKey());
            for (String n : names) {
                if (k.equals(n)) {
                    return e.getValue();
                }
            }
        }
        return null;
    }

    private static void walk(JsonNode node, String key, Acc acc) {
        if (node.isObject()) {
            String k = key == null ? "" : norm(key);
            if (k.equals("agentmetrics")) {
                // 1.0.96's usage file splits the session's modelMetrics by agent here (main, and each subagent).
                // The top-level modelMetrics already holds the totals, so reading these too would count every token twice.
                return;
            }
            if (k.equals("modelmetrics")) {
                acc.metricsSeen = true;
                var it = node.fields();
                while (it.hasNext()) {
                    var e = it.next();
                    acc.models.add(e.getKey());
                    JsonNode usage = field(e.getValue(), "usage");
                    JsonNode u = usage != null ? usage : e.getValue();
                    acc.mIn = add(acc.mIn, field(u, "inputtokens"));
                    acc.mOut = add(acc.mOut, field(u, "outputtokens"));
                    acc.mCacheRead = add(acc.mCacheRead, field(u, "cachereadtokens"));
                    acc.mCacheWrite = add(acc.mCacheWrite, field(u, "cachewritetokens"));
                    acc.mReasoning = add(acc.mReasoning, field(u, "reasoningtokens"));
                }
            }
            String type = node.path("type").asText("");
            if (type.toLowerCase(Locale.ROOT).contains("usage") && node.has("data")) {
                JsonNode d = node.get("data");
                if (field(d, "inputtokens") != null || field(d, "outputtokens") != null) {
                    acc.eventsSeen = true;
                    acc.eIn = add(acc.eIn, field(d, "inputtokens"));
                    acc.eOut = add(acc.eOut, field(d, "outputtokens"));
                    acc.eCacheRead = add(acc.eCacheRead, field(d, "cachereadtokens"));
                    acc.eCacheWrite = add(acc.eCacheWrite, field(d, "cachewritetokens"));
                    acc.eReasoning = add(acc.eReasoning, field(d, "reasoningtokens"));
                }
            }
            var it = node.fields();
            while (it.hasNext()) {
                var e = it.next();
                String nk = norm(e.getKey());
                JsonNode v = e.getValue();
                switch (nk) {
                    case "premiumrequests", "totalpremiumrequests", "premiumrequestcost", "totalpremiumrequestcost" ->
                            acc.premium = max(acc.premium, v);
                    case "aicredits", "totalaicredits" -> acc.credits = max(acc.credits, v);
                    // B-21: the CLI's accountingSnapshot (copilot-usage.json) gives nano AI units; the session total is the largest
                    case "totalnanoaiu" -> acc.credits = max(acc.credits, v != null && v.isNumber()
                            ? JsonNodeFactory.instance.numberNode(v.asDouble() / 1e9) : null);
                    case "totalapidurationms", "apidurationms" -> acc.apiMs = maxLong(acc.apiMs, v);
                    case "sessiondurationms" -> acc.sessionMs = maxLong(acc.sessionMs, v);
                    case "model", "currentmodel", "selectedmodel", "modelid" -> {
                        if (v.isTextual() && !v.asText().isBlank()) {
                            acc.models.add(v.asText());
                        }
                    }
                    case "totalinputtokens" -> {
                        acc.flatSeen = true;
                        acc.fIn = maxLong(acc.fIn, v);
                    }
                    case "totaloutputtokens" -> {
                        acc.flatSeen = true;
                        acc.fOut = maxLong(acc.fOut, v);
                    }
                    default -> {
                    }
                }
                walk(v, e.getKey(), acc);
            }
        } else if (node.isArray()) {
            for (JsonNode c : node) {
                walk(c, key, acc);
            }
        }
    }
}
