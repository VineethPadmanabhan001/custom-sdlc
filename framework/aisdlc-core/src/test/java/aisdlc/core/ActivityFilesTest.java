package aisdlc.core;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ActivityFilesTest {

    @TempDir
    Path repo;

    @Test
    void pathsAreUnderLocalActivity() {
        ActivityFiles f = new ActivityFiles(repo);
        assertThat(f.agents()).isEqualTo(repo.toAbsolutePath().normalize().resolve(".aisdlc/local/activity/agents.jsonl"));
        assertThat(f.tools().getFileName().toString()).isEqualTo("tools.jsonl");
        assertThat(ActivityFiles.rotated(f.tools()).getFileName().toString()).isEqualTo("tools.1.jsonl");
    }

    @Test
    void linesHaveTheirFixedShapeAndOrder() {
        assertThat(Json.compact(ActivityFiles.agentLine("t", "subagentStart", "s", "aisdlc:griller", "p", null)))
                .isEqualTo("{\"time\":\"t\",\"event\":\"subagentStart\",\"sessionId\":\"s\",\"agent\":\"aisdlc:griller\","
                        + "\"transcriptPath\":\"p\",\"stopReason\":null}");
        assertThat(Json.compact(ActivityFiles.toolLine("t", "s", "edit", "a.md", "allow")))
                .isEqualTo("{\"time\":\"t\",\"sessionId\":\"s\",\"tool\":\"edit\",\"summary\":\"a.md\",\"decision\":\"allow\"}");
    }

    @Test
    void appendsOneLineEachAndReadsThemBack() throws Exception {
        Path file = new ActivityFiles(repo).tools();
        assertThat(ActivityFiles.append(file, ActivityFiles.toolLine("t1", "s", "view", "a", "allow"))).isTrue();
        assertThat(ActivityFiles.append(file, ActivityFiles.toolLine("t2", "s", "edit", "b", "deny"))).isTrue();
        Files.writeString(file, "not json\n[1]\n", java.nio.file.StandardOpenOption.APPEND);
        List<JsonNode> lines = ActivityFiles.readLines(file);
        assertThat(lines).extracting(n -> n.get("time").asText()).containsExactly("t1", "t2");
        assertThat(Files.readString(file)).doesNotContain("\r");
    }

    @Test
    void aLargeFileIsRotatedAndTheRotatedLinesAreReadFirst() throws Exception {
        Path file = new ActivityFiles(repo).tools();
        Files.createDirectories(file.getParent());
        String old = Json.compact(ActivityFiles.toolLine("old", "s", "view", "x".repeat(200), "allow")) + "\n";
        StringBuilder big = new StringBuilder();
        while (big.length() <= ActivityFiles.ROTATE_BYTES) {
            big.append(old);
        }
        Files.writeString(file, big);
        Files.writeString(ActivityFiles.rotated(file), "{\"time\":\"older\"}\n");
        assertThat(ActivityFiles.append(file, ActivityFiles.toolLine("new", "s", "edit", "a", "allow"))).isTrue();
        assertThat(Files.size(file)).isLessThan(1000);
        assertThat(Files.size(ActivityFiles.rotated(file))).isGreaterThan(ActivityFiles.ROTATE_BYTES);
        List<JsonNode> lines = ActivityFiles.readLines(file);
        assertThat(lines.get(0).get("time").asText()).isEqualTo("old");
        assertThat(lines.get(lines.size() - 1).get("time").asText()).isEqualTo("new");
    }

    @Test
    void aFailedWriteReturnsFalseAndNeverThrows() throws Exception {
        Files.createDirectories(repo.resolve(".aisdlc/local"));
        Files.writeString(repo.resolve(".aisdlc/local/activity"), "a file where the folder should be");
        assertThat(ActivityFiles.append(new ActivityFiles(repo).agents(),
                ActivityFiles.agentLine("t", "subagentStart", null, null, null, null))).isFalse();
        assertThat(ActivityFiles.readLines(new ActivityFiles(repo).agents())).isEmpty();
    }

    @Test
    void theWatchDefaultsAreBuiltIn() {
        Config c = Config.load(repo, Locations.of(null, null));
        assertThat(c.getString("watch.source")).isEqualTo("auto");
        assertThat(c.getString("watch.copilotHome")).isNull();
    }

    @Test
    void parseLineAcceptsOnlyObjects() {
        assertThat(ActivityFiles.parseLine("{\"a\":1}\r")).isNotNull();
        assertThat(ActivityFiles.parseLine("")).isNull();
        assertThat(ActivityFiles.parseLine("{broken")).isNull();
        assertThat(ActivityFiles.parseLine("\"text\"")).isNull();
    }
}
