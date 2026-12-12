package aisdlc.core;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ToolSummariesTest {

    @TempDir
    Path cwd;

    private static JsonNode args(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return Json.mapper().valueToTree(m);
    }

    private String sum(String tool, JsonNode a) {
        return ToolSummaries.summarize(tool, a, cwd.toString());
    }

    @Test
    void fileToolsShowThePathRelativeToTheSessionFolder() {
        String inside = cwd.resolve("src/main/A.java").toString();
        assertThat(sum("create", args("path", inside, "file_text", "class A { secret }"))).isEqualTo("src/main/A.java");
        assertThat(sum("edit", args("path", inside, "old_str", "old body", "new_str", "new body")))
                .isEqualTo("src/main/A.java");
        assertThat(sum("view", args("path", cwd.toString()))).isEqualTo(".");
        String outside = cwd.getParent().resolve("elsewhere/B.java").toString();
        assertThat(sum("view", args("path", outside))).isEqualTo(outside);
        assertThat(sum("view", args("path", "relative/C.md"))).isEqualTo("relative/C.md");
    }

    @Test
    void pathsCompareWithoutCaseOnWindows() {
        if (!ToolSummaries.windows()) {
            return;
        }
        String upper = cwd.toString().toUpperCase() + "\\X.md";
        assertThat(ToolSummaries.relative(upper, cwd.toString())).isEqualTo("X.md");
    }

    @Test
    void shellsShowTheDescriptionElseTheCommand() {
        assertThat(sum("powershell", args("command", "mvn -q verify", "description", "Run the build")))
                .isEqualTo("Run the build");
        assertThat(sum("powershell", args("command", "git   status\n  --short"))).isEqualTo("git status --short");
        assertThat(sum("bash", args("command", "ls -la"))).isEqualTo("ls -la");
    }

    @Test
    void grepAndGlobShowThePatternAndPath() {
        assertThat(sum("grep", args("pattern", "TODO", "path", cwd.resolve("src").toString()))).isEqualTo("TODO in src");
        assertThat(sum("glob", args("pattern", "**/*.java"))).isEqualTo("**/*.java");
        assertThat(sum("grep", args("pattern", "x", "glob", "*.md"))).isEqualTo("x (*.md)");
    }

    @Test
    void taskShowsTheAgentTypeAndDescriptionButNeverThePrompt() {
        String s = sum("task", args("agent_type", "aisdlc:griller", "description", "Grill round 1",
                "prompt", "a very long brief with the whole design"));
        assertThat(s).isEqualTo("aisdlc:griller: Grill round 1");
        assertThat(sum("task", args("description", "only this"))).isEqualTo("only this");
    }

    @Test
    void skillShowsItsName() {
        assertThat(sum("skill", args("skill", "aisdlc:grill"))).isEqualTo("aisdlc:grill");
    }

    @Test
    void otherToolsShowTheFirstShortTextArgumentAndNeverLongOnes() {
        assertThat(sum("web_fetch", args("url", "https://example.org/x", "max_length", 5000)))
                .isEqualTo("https://example.org/x");
        assertThat(sum("report_intent", args("intent", "Reading the design"))).isEqualTo("Reading the design");
        assertThat(sum("odd_tool", args("content", "file body", "prompt", "brief", "body", "x", "input", "typed")))
                .isEmpty();
        assertThat(sum("odd_tool", args("notes", "line one\nline two", "label", "short one"))).isEqualTo("short one");
        assertThat(sum("odd_tool", args("blob", "y".repeat(300)))).isEmpty();
        assertThat(sum("odd_tool", null)).isEmpty();
    }

    @Test
    void argumentsGivenAsAJsonStringAreRead() {
        JsonNode asText = Json.mapper().getNodeFactory().textNode("{\"command\":\"git log\"}");
        assertThat(sum("powershell", asText)).isEqualTo("git log");
    }

    @Test
    void patchToolsShowTheFileNamesOnly() {
        String patch = "*** Begin Patch\n*** Update File: " + cwd.resolve("a/B.java") + "\n@@\n-secret old\n+secret new\n";
        String s = sum("apply_patch", args("input", patch));
        assertThat(s).isEqualTo("a/B.java").doesNotContain("secret");
    }

    @Test
    void everySummaryIsFoldedAndCutAt120() {
        String s = sum("powershell", args("description", "word ".repeat(100)));
        assertThat(s).hasSize(ToolSummaries.MAX).endsWith("...").doesNotContain("  ");
        assertThat(ToolSummaries.cut("abc", 120)).isEqualTo("abc");
        assertThat(ToolSummaries.firstLine("\n\n  first  line \nsecond", 120)).isEqualTo("first line");
        assertThat(ToolSummaries.fold(" a \t b\r\n c ")).isEqualTo("a b c");
    }
}
