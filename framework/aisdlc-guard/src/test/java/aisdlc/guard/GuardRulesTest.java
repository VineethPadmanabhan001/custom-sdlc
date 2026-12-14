package aisdlc.guard;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Clock;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Details beyond the shared vectors: helpers, direct construction, the shape of reasons. */
class GuardRulesTest {

    @TempDir
    Path repo;

    private final Clock clock = Clock.fixed(Instant.parse("2026-12-13T10:00:00Z"));

    private GuardDecision decide(HookInput in) {
        return GuardRules.decide(in, RepoContext.of(repo, clock));
    }

    @Test
    void aRepoWithoutAGuardFileAllowsEverything() {
        assertThat(decide(HookInput.of("powershell", "git push", List.of(), "")).isAllow()).isTrue();
    }

    @Test
    void everyDenialNamesAbandonAndHookOutputIsOneLine() {
        GuardState.write(repo, new GuardState.Run("R-1", "2026-12-13T12:00:00Z", null), null);
        GuardDecision d = decide(HookInput.of("powershell", "git push", List.of(), ""));
        assertThat(d.kind()).isEqualTo(GuardDecision.Kind.DENY);
        assertThat(d.reason()).contains("aisdlc step --abandon");
        assertThat(d.toHookOutput()).startsWith("{\"permissionDecision\":\"deny\",\"permissionDecisionReason\":\"")
                .doesNotContain("\n");
    }

    @Test
    void anAskIsOnlyAskedNeverDeniedAndAnAllowPrintsNothing() {
        GuardState.write(repo, null, null);
        GuardDecision d = decide(HookInput.of("powershell", "aisdlc state advance", List.of(), ""));
        assertThat(d.kind()).isEqualTo(GuardDecision.Kind.ASK);
        assertThat(d.toHookOutput()).contains("\"permissionDecision\":\"ask\"");
        assertThat(GuardDecision.allow().toHookOutput()).isNull();
    }

    @Test
    void aSubfolderCwdResolvesRelativePathsAgainstIt() {
        GuardState.write(repo, new GuardState.Run("R-1", "2026-12-13T12:00:00Z", null), null);
        String cwd = repo.resolve(".aisdlc").toString();
        GuardDecision d = decide(HookInput.of("edit", "", List.of("local/x.txt"), cwd));
        assertThat(d.kind()).isEqualTo(GuardDecision.Kind.DENY);
    }

    @Test
    void relativePathHelperNormalisesAndStripsTheRoot() {
        Path root = repo.toAbsolutePath().normalize();
        String r = root.toString().replace('\\', '/');
        assertThat(GuardRules.relative(r + "/a/../b/./c.txt", "", root)).isEqualTo("b/c.txt");
        assertThat(GuardRules.relative("a\\b.txt", "", root)).isEqualTo("a/b.txt");
        assertThat(GuardRules.relative(r, "", root)).isEmpty();
        assertThat(GuardRules.relative("../outside.txt", "", root)).doesNotStartWith("..").contains("outside.txt");
        assertThat(GuardRules.relative("x.txt", r + "/sub", root)).isEqualTo("sub/x.txt");
    }

    @Test
    void aisdlcArgsFindsTheProgramWhereverItStands() {
        assertThat(GuardRules.aisdlcArgs(new String[] {"aisdlc", "state", "advance"})).containsExactly("state", "advance");
        assertThat(GuardRules.aisdlcArgs(new String[] {"java", "-jar", "x/aisdlc.jar", "STATUS"})).containsExactly("status");
        // A1: after an assignment, as an argument, in a block
        assertThat(GuardRules.aisdlcArgs(new String[] {"echo", "aisdlc", "state"})).containsExactly("state");
        assertThat(GuardRules.aisdlcArgs(new String[] {"$r", "=", "C:\\t\\aisdlc.exe", "mode", "full"}))
                .containsExactly("mode", "full");
        assertThat(GuardRules.aisdlcArgs(new String[] {"$o", "=", "java", "-jar", "aisdlc-cli-1.0.jar", "status"}))
                .containsExactly("status");
        assertThat(GuardRules.callsIn(new String[] {"Write-Output", "aisdlc", "status", "aisdlc", "state", "advance"}))
                .containsExactly(List.of("status", "aisdlc", "state", "advance"), List.of("state", "advance"));
        // the documents folder is a folder, and the wider names count only first in the segment
        assertThat(GuardRules.aisdlcArgs(new String[] {"cd", "docs/aisdlc"})).isNull();
        assertThat(GuardRules.aisdlcArgs(new String[] {"Get-ChildItem", "C:\\r\\docs\\aisdlc", "-Recurse"})).isNull();
        assertThat(GuardRules.aisdlcArgs(new String[] {"Get-ChildItem", "docs/aisdlc-notes"})).isNull();
        assertThat(GuardRules.aisdlcArgs(new String[] {"aisdlc-ui.cmd", "x"})).containsExactly("x");
        assertThat(GuardRules.aisdlcArgs(new String[] {"aisdlc", "--json", "--repo", "r", "status"})).containsExactly("status");
        assertThat(GuardRules.aisdlcArgs(new String[] {"aisdlc"})).isEmpty();
    }

    @Test
    void theScannerCutsOutsideQuotedTextOnlyAndGivesUpOnQuotingItCannotRead() {
        List<GuardRules.Piece> p = GuardRules.scan("aisdlc questions add --question \"a; b\" --why 'c | d'; git status");
        assertThat(p).hasSize(2);
        assertThat(p.get(0).full()).isEqualTo("aisdlc questions add --question \"a; b\" --why \"c | d\"");
        assertThat(p.get(0).code()).isEqualTo("aisdlc questions add --question \"\" --why \"\"");
        assertThat(p.get(1).raw()).isEqualTo(" git status");
        // a one-word quoted text stays in the code, without a redirect
        assertThat(GuardRules.scan("& \"Set-Content\" x").get(1).code()).isEqualTo(" \"Set-Content\" x");
        assertThat(GuardRules.scan("Select-String \"=>\"").get(0).code()).isEqualTo("Select-String \"= \"");
        // escapes inside quotes
        assertThat(GuardRules.scan("x \"a`\" ; b\" ; y")).hasSize(2);
        assertThat(GuardRules.scan("x 'it''s; ok' ; y")).hasSize(2);
        assertThat(GuardRules.scan("x \"say \"\"hi\"\"; now\" ; y")).hasSize(2);
        // not plain: the caller cuts at every separator
        for (String s : List.of("x \"$(y; z)\"", "x \"open", "x 'open", "a `; b", "a # it's", "@\"\nx\n\"@",
                "x \u201ca; b\u201d")) {
            assertThat(GuardRules.scan(s)).as(s).isNull();
        }
    }

    @Test
    void humanOnlyAndAgentListsMatchTheDesign() {
        for (String c : List.of("state advance", "state skip 2", "questions import f.md", "mode full", "step --abandon",
                "precheck --force", "task done T-1 --by-hand", "plan revise", "pr record 1", "pr merged 1",
                "check contract --override x")) {
            assertThat(GuardRules.humanOnly(List.of(c.split(" ")))).as(c).isTrue();
        }
        for (String c : List.of("state show", "questions answer GQ-1", "step", "task done T-1", "precheck", "check state")) {
            assertThat(GuardRules.humanOnly(List.of(c.split(" ")))).as(c).isFalse();
        }
        for (String c : List.of("questions add", "questions set-status GQ-1 answered", "status", "config get a.b", "docs api",
                "test", "review record", "step --after S-1 --token t")) {
            assertThat(GuardRules.agentMayRun(List.of(c.split(" ")))).as(c).isTrue();
        }
        for (String c : List.of("questions answer GQ-1", "questions list", "check contract", "ingest x", "start f", "state show")) {
            assertThat(GuardRules.agentMayRun(List.of(c.split(" ")))).as(c).isFalse();
        }
    }

    @Test
    void humanOnlyHoldsStateAcceptEdit() {
        assertThat(GuardRules.humanOnly(List.of("state", "accept-edit", "plan.md", "--reason", "x"))).isTrue();
        assertThat(GuardRules.humanOnly(List.of("state", "rebuild"))).isFalse();
    }

    @Test
    void commandsPerRoleFollowSectionSevenOfTheBuildSpec() {
        String[][] allowed = {
            {"griller", "questions add", "questions set-status", "status", "config get", "docs api", "step --after S-1"},
            {"planner", "questions add", "status", "config get", "docs web", "check plan --json", "step"},
            {"builder", "test --expect-fail", "docs api", "questions add", "status", "config get", "step",
                "mkdir src/main/java/x", "mkdir a b"},
            {"reviewer", "test", "docs api", "review record --finding RF-1", "status", "config get", "step"}};
        String[][] refused = {
            {"griller", "test", "review record", "check plan", "commit", "mkdir src/x"},
            {"planner", "test", "review record", "questions set-status GQ-1 x", "check contract", "commit", "mkdir src/x"},
            {"builder", "questions set-status GQ-1 x", "review record", "check plan", "commit", "precheck"},
            {"reviewer", "questions add", "questions set-status GQ-1 x", "check plan", "commit", "mkdir src/x"}};
        for (String[] row : allowed) {
            for (int i = 1; i < row.length; i++) {
                assertThat(GuardRules.agentMayRun(row[0], List.of(row[i].split(" ")))).as(row[0] + ": " + row[i]).isTrue();
            }
        }
        for (String[] row : refused) {
            for (int i = 1; i < row.length; i++) {
                assertThat(GuardRules.agentMayRun(row[0], List.of(row[i].split(" ")))).as(row[0] + ": " + row[i]).isFalse();
            }
        }
        assertThat(GuardRules.agentMayRun("", List.of("review", "record"))).as("1a list").isTrue();
        assertThat(GuardRules.agentMayRun("", List.of("mkdir", "x"))).as("mkdir is the builder role's only (WP41)").isFalse();
    }

    /** Slice 2 (WP48): every role's reads, the retro role, and the developer's commands no agent may run. */
    @Test
    void slice2CommandsPerRole() {
        List<String> reads = List.of("input list", "input list --json", "note list", "knowledge find order status",
                "knowledge show java.logging --section must", "deps show", "deps find OrderClient --max 5");
        List<String> developerOnly = List.of("input add spec.md", "input remove spec", "input done", "note add --from n.md",
                "note withdraw DN-001 --reason x", "deps map", "knowledge list", "knowledge matches");
        for (String role : List.of("griller", "planner", "builder", "reviewer")) {
            for (String c : reads) {
                assertThat(GuardRules.agentMayRun(role, List.of(c.split(" ")))).as(role + ": " + c).isTrue();
            }
            for (String c : developerOnly) {
                assertThat(GuardRules.agentMayRun(role, List.of(c.split(" ")))).as(role + ": " + c).isFalse();
            }
            assertThat(GuardRules.agentMayRun(role, List.of("retro", "suggest"))).as(role + ": retro suggest").isFalse();
        }
        for (String c : List.of("retro suggest --from docs/aisdlc/f/retro-suggestions.json", "knowledge find logging",
                "knowledge show java.logging", "deps show", "deps find OrderClient", "docs api x", "docs web u", "status",
                "config get a.b", "--help", "-v", "step --after S-1 --token t")) {
            assertThat(GuardRules.agentMayRun("retro", List.of(c.split(" ")))).as("retro: " + c).isTrue();
        }
        List<String> retroRefused = new java.util.ArrayList<>(developerOnly);
        retroRefused.addAll(List.of("input list", "note list", "retro", "questions add", "questions set-status GQ-1 x", "test",
                "review record", "check plan", "mkdir x", "precheck"));
        for (String c : retroRefused) {
            assertThat(GuardRules.agentMayRun("retro", List.of(c.split(" ")))).as("retro: " + c).isFalse();
        }
        // the 1a list (no role) is as before
        for (String c : List.of("input list", "knowledge find x", "deps show", "retro suggest")) {
            assertThat(GuardRules.agentMayRun("", List.of(c.split(" ")))).as("1a: " + c).isFalse();
        }
        for (String c : List.of("knowledge waive java.logging --reason x", "needs done P1-T1", "needs done P1-T1 --reason x")) {
            assertThat(GuardRules.humanOnly(List.of(c.split(" ")))).as(c).isTrue();
        }
    }

    @Test
    void aRetroStepMayEditOnlyItsSuggestionsFile() {
        GuardState.write(repo, new GuardState.Run("R-1", "2026-12-13T12:00:00Z", new GuardState.AgentStep("aisdlc:retro",
                "retro", 12, "order-status", null, List.of("plan.md"), List.of())), null);
        String root = repo.toAbsolutePath().normalize().toString().replace('\\', '/');
        assertThat(decide(HookInput.of("create", "", List.of(root + "/docs/aisdlc/order-status/retro-suggestions.json"), ""))
                .isAllow()).isTrue();
        for (String p : List.of("docs/aisdlc/order-status/research.md", "docs/aisdlc/order-status/design/retro-suggestions.json",
                "docs/aisdlc/beta/retro-suggestions.json", "src/main/java/A.java", "retro-suggestions.json")) {
            GuardDecision d = decide(HookInput.of("edit", "", List.of(root + "/" + p), ""));
            assertThat(d.kind()).as(p).isEqualTo(GuardDecision.Kind.DENY);
            assertThat(d.reason()).as(p).contains("a retro step may edit only");
        }
    }
}
