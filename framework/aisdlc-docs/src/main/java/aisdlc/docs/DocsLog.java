package aisdlc.docs;

import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Map;

/**
 * The docs fetch log, {@code .aisdlc/local/docs-log.jsonl} (spec 6.8, O-31): one JSON line per call, refused calls
 * included, never any page text. A call whose line cannot be written fails: the log is part of the egress control.
 */
public final class DocsLog {

    /** Longest URL or reason kept in a line. */
    static final int MAX_FIELD = 500;

    private final Path file;

    public DocsLog(Path file) {
        this.file = file;
    }

    /** Appends one line (one write, so concurrent calls do not interleave). */
    public void append(Map<String, Object> line) {
        try {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            byte[] bytes = (Json.compact(line) + "\n").getBytes(StandardCharsets.UTF_8);
            Files.write(file, bytes, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw AisdlcException.internal("cannot write the docs log " + file + ": " + e.getMessage(), e);
        }
    }

    /** How many calls the log holds for a feature (all of them when {@code feature} is null). */
    public static int count(Path file, String feature) {
        if (!Files.isRegularFile(file)) {
            return 0;
        }
        try {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            int n = 0;
            for (String l : lines) {
                if (l.isBlank()) {
                    continue;
                }
                try {
                    var node = Json.parse(l);
                    if (feature == null || (node.hasNonNull("feature") && feature.equals(node.get("feature").asText()))) {
                        n++;
                    }
                } catch (RuntimeException e) {
                    // a damaged line is not a call
                }
            }
            return n;
        } catch (IOException e) {
            throw AisdlcException.internal("cannot read the docs log " + file + ": " + e.getMessage(), e);
        }
    }

    static String clip(String s) {
        if (s == null || s.length() <= MAX_FIELD) {
            return s;
        }
        return s.substring(0, MAX_FIELD) + "...";
    }
}
