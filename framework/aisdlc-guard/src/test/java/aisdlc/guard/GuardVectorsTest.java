package aisdlc.guard;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Clock;
import aisdlc.core.Ids;
import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;

/** Runs every case of {@code platform/guards/test-vectors.json} against {@link GuardRules}. */
class GuardVectorsTest {

    static final Path VECTORS = Path.of("..", "platform", "guards", "test-vectors.json");

    @TempDir
    Path tmp;

    @Test
    void thereAreEnoughVectorsAndEveryRuleHasOne() {
        JsonNode doc = Json.readTree(VECTORS);
        assertThat(doc.get("cases").size()).isGreaterThanOrEqualTo(40);
        List<String> ids = new ArrayList<>();
        doc.get("cases").forEach(c -> ids.add(c.get("id").asText()));
        assertThat(ids).doesNotHaveDuplicates();
        for (String prefix : List.of("nofile-", "idle-ask-", "expired-", "run-deny-git-", "run-deny-net-",
                "run-deny-local-", "run-deny-jarfile-", "griller-deny-edit-", "griller-allow-aisdlc-",
                "griller-deny-aisdlc-", "run-deny-web-", "malformed-", "builder-",
                // slice 1b
                "1b-humanonly-", "1b-cmd-", "1b-git-readonly-", "1b-reviewer-deny-edit-", "1b-reviewer-deny-write-",
                "1b-reviewer-allow-read-", "1b-planner-deny-edit-reviews-", "1b-lock-planner-", "1b-lock-griller-",
                "1b-lock-shell-", "1b-jarowned-",
                // slice 1c (O-95)
                "1c-griller-deny-edit-reviews-", "1c-griller-allow-edit-",
                // WP41: the builder's aisdlc mkdir
                "1b-mkdir-builder-allow", "1b-mkdir-planner-deny", "1b-mkdir-reviewer-deny", "1b-mkdir-griller-deny",
                // review fixes: an aisdlc call anywhere (A1), quoted text (A16)
                "rv-a1-ask-", "rv-a1-deny-", "rv-a1-allow-", "rv-a16-allow-", "rv-a16-deny-",
                // the branch and its commit stay put during an agent step (A21)
                "rv-a21-deny-", "rv-a21-allow-",
                // no agent step changes the build settings (A3)
                "rv-a3-deny-edit-", "rv-a3-deny-shell-", "rv-a3-allow-",
                // another feature's documents; git submodule reaches a remote
                "rv-docs-deny-", "rv-docs-allow-", "rv-submodule-deny-", "rv-submodule-allow-",
                // no agent runs contract effective; build settings created by an agent (FP4's two items)
                "rv-fp4-deny-", "rv-fp4-allow-",
                // slice 2 (WP48): notes.md and inputs/ are the jar's, with lookalikes allowed
                "s2-griller-deny-edit-notes-md", "s2-planner-deny-edit-inputs-chunk", "s2-builder-deny-shell-write-inputs",
                "s2-retro-deny-edit-notes-md", "s2-run-deny-shell-", "s2-griller-allow-edit-design-",
                "s2-run-allow-shell-inputs-elsewhere", "s2-griller-allow-edit-knowledge-flags",
                // slice 2: the reads per role, the developer's commands refused, the retro role, human-only
                "s2-griller-allow-knowledge-find", "s2-builder-allow-", "s2-reviewer-allow-", "s2-builder-opus-",
                "s2-griller-deny-input-", "s2-builder-deny-input-", "s2-builder-deny-deps-map",
                "s2-griller-deny-knowledge-", "s2-retro-allow-", "s2-retro-deny-input-done",
                "s2-retro-allow-edit-retro-suggestions", "s2-retro-deny-edit-", "s2-any-ask-knowledge-waive",
                "s2-any-ask-needs-done")) {
            assertThat(ids).anyMatch(i -> i.startsWith(prefix));
        }
    }

    /** Maven runs the Java form only. The PowerShell form takes a quarter of an hour, so its own suite leaves a mark instead. */
    @Test
    void thePowerShellFormWasTestedAfterItsLastChange() throws Exception {
        Path folder = VECTORS.getParent();
        Path mark = folder.resolve("tested.txt");
        String run = "guard.ps1 or test-vectors.json changed after the last green run of the PowerShell suite. In the folder "
                + "framework run: pwsh -NoProfile -File platform\\guards\\Test-Guard.ps1";
        assertThat(mark).as(run).isRegularFile();
        List<String> lines = Files.readAllLines(mark);
        for (String file : List.of("guard.ps1", "test-vectors.json")) {
            String text = Files.readString(folder.resolve(file)).replace("\r\n", "\n").replace("\uFEFF", "");
            assertThat(lines).as(run).contains(file + " " + Ids.sha256(text));
        }
        assertThat(lines).contains("cases " + Json.readTree(VECTORS).get("cases").size());
    }

    @TestFactory
    Stream<DynamicTest> vectors() {
        JsonNode doc = Json.readTree(VECTORS);
        Clock clock = Clock.fixed(Instant.parse(doc.get("now").asText()));
        JsonNode guards = doc.get("guards");
        List<DynamicTest> tests = new ArrayList<>();
        int n = 0;
        for (JsonNode c : doc.get("cases")) {
            Path repo = tmp.resolve("r" + (n++));
            tests.add(DynamicTest.dynamicTest(c.get("id").asText(), () -> run(c, guards, repo, clock)));
        }
        return tests.stream();
    }

    private void run(JsonNode c, JsonNode guards, Path repo, Clock clock) throws Exception {
        Files.createDirectories(repo.resolve(".aisdlc/local"));
        JsonNode g = c.get("guard");
        if (g != null && !g.isNull()) {
            JsonNode def = guards.get(g.asText());
            String text = def.isTextual() ? def.asText() : Json.pretty(def) + "\n";
            Files.writeString(repo.resolve(".aisdlc/local/guard.json"), text);
        }
        String root = repo.toAbsolutePath().normalize().toString().replace('\\', '/');
        JsonNode in = c.get("input");
        String raw;
        if (in.isTextual()) {
            raw = in.asText().replace("{repo}", root);
        } else {
            JsonNode filled = fill(in, root);
            if (filled instanceof ObjectNode o && !o.has("cwd")) {
                o.put("cwd", root);
            }
            raw = Json.compact(filled);
        }
        GuardDecision d = GuardRules.decide(HookInput.parse(raw), RepoContext.of(repo, clock));
        assertThat(d.kind().word()).as(c.get("id").asText() + " -> " + d.reason()).isEqualTo(c.get("expect").asText());
        if (c.has("reasonContains")) {
            assertThat(d.reason()).contains(c.get("reasonContains").asText());
        }
        if (d.isAllow()) {
            assertThat(d.toHookOutput()).isNull();
        } else {
            assertThat(Json.parse(d.toHookOutput()).get("permissionDecision").asText()).isEqualTo(d.kind().word());
        }
    }

    static JsonNode fill(JsonNode n, String root) {
        if (n.isTextual()) {
            return TextNode.valueOf(n.asText().replace("{repo}", root));
        }
        if (n.isObject()) {
            ObjectNode o = Json.mapper().createObjectNode();
            n.fields().forEachRemaining(e -> o.set(e.getKey(), fill(e.getValue(), root)));
            return o;
        }
        if (n.isArray()) {
            ArrayNode a = Json.mapper().createArrayNode();
            n.forEach(x -> a.add(fill(x, root)));
            return a;
        }
        return n;
    }
}
