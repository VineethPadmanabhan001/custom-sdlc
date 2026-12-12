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
    void aisdlcArgsFindsTheProgramOnlyAtCommandPosition() {
        assertThat(GuardRules.aisdlcArgs(new String[] {"aisdlc", "state", "advance"})).containsExactly("state", "advance");
        assertThat(GuardRules.aisdlcArgs(new String[] {"java", "-jar", "x/aisdlc.jar", "STATUS"})).containsExactly("status");
        assertThat(GuardRules.aisdlcArgs(new String[] {"echo", "aisdlc", "state"})).isNull();
        assertThat(GuardRules.aisdlcArgs(new String[] {"cd", "docs/aisdlc"})).isNull();
        assertThat(GuardRules.aisdlcArgs(new String[] {"aisdlc", "--json", "--repo", "r", "status"})).containsExactly("status");
        assertThat(GuardRules.aisdlcArgs(new String[] {"aisdlc"})).isEmpty();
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
}
