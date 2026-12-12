package aisdlc.docs;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Json;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DocsLogTest {

    @TempDir
    Path tmp;

    private static Map<String, Object> line(String feature, String result) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kind", "web");
        m.put("feature", feature);
        m.put("result", result);
        return m;
    }

    @Test
    void eachCallIsOneLineAndTheFolderIsCreated() throws Exception {
        Path file = tmp.resolve("a").resolve("docs-log.jsonl");
        DocsLog log = new DocsLog(file);
        log.append(line("x", "ok"));
        log.append(line("x", "refused"));
        List<String> lines = Files.readAllLines(file);
        assertThat(lines).hasSize(2);
        assertThat(Json.parse(lines.get(1)).get("result").asText()).isEqualTo("refused");
    }

    @Test
    void aLineHoldsNoNewline() throws Exception {
        Path file = tmp.resolve("l.jsonl");
        Map<String, Object> m = line("x", "ok");
        m.put("reason", "two\nlines");
        new DocsLog(file).append(m);
        assertThat(Files.readAllLines(file)).hasSize(1);
    }

    @Test
    void countsCallsPerFeature() {
        Path file = tmp.resolve("l.jsonl");
        DocsLog log = new DocsLog(file);
        log.append(line("a", "ok"));
        log.append(line("a", "refused"));
        log.append(line("b", "ok"));
        log.append(line(null, "ok"));
        assertThat(DocsLog.count(file, "a")).isEqualTo(2);
        assertThat(DocsLog.count(file, "b")).isEqualTo(1);
        assertThat(DocsLog.count(file, null)).isEqualTo(4);
        assertThat(DocsLog.count(tmp.resolve("none"), "a")).isZero();
    }

    @Test
    void aDamagedLineIsNotCounted() throws Exception {
        Path file = tmp.resolve("l.jsonl");
        new DocsLog(file).append(line("a", "ok"));
        Files.writeString(file, "{not json\n", java.nio.file.StandardOpenOption.APPEND);
        assertThat(DocsLog.count(file, null)).isEqualTo(1);
    }

    @Test
    void clipKeepsLongTextShort() {
        assertThat(DocsLog.clip("a".repeat(2000))).hasSize(DocsLog.MAX_FIELD + 3);
        assertThat(DocsLog.clip("short")).isEqualTo("short");
        assertThat(DocsLog.clip(null)).isNull();
    }
}
