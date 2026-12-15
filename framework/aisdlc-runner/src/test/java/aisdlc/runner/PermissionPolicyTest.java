package aisdlc.runner;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.copilot.PermissionAsk;
import aisdlc.copilot.PermissionReply;
import aisdlc.core.Json;
import aisdlc.engine.TestEnv;
import aisdlc.guard.RepoContext;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The permission handler of UI sessions (7.2, 7.3), on a repo whose griller step is open (so {@code guard.json} holds
 * an active run): guard refusals never reach the broker; everything else does, with the scopes of 7.3; a choice for the
 * run allows later requests it covers without the screen; choices are dropped at the run's end; every failure rejects.
 */
class PermissionPolicyTest {

    static final String F = TestEnv.FEATURE;

    @TempDir
    Path tmp;

    TestEnv env;
    TestPermissions broker;
    List<PendingPermission> seen;
    PermissionPolicy policy;
    int n;

    @BeforeEach
    void setUp() throws Exception {
        env = new TestEnv(tmp);
        env.readyForGrill();
        assertThat(env.steps.step(F, "ui", false).kind).isEqualTo("agent"); // an active run, the griller's step open
        broker = new TestPermissions();
        seen = new CopyOnWriteArrayList<>();
        policy = new PermissionPolicy(env.root, env.clock, broker, (f, p) -> seen.add(p));
    }

    PermissionAsk ask(String kind, Object... fields) {
        Map<String, Object> raw = new java.util.LinkedHashMap<>();
        for (int i = 0; i < fields.length; i += 2) {
            raw.put((String) fields[i], fields[i + 1]);
        }
        n++;
        return PermissionAsk.of("perm-" + n, "session-1", "call-" + n, kind, Json.mapper().valueToTree(raw));
    }

    static PermissionReply now(CompletionStage<PermissionReply> stage) {
        CompletableFuture<PermissionReply> f = stage.toCompletableFuture();
        assertThat(f).as("answered at once").isDone();
        return f.join();
    }

    @Test
    void guardRefusalsNeverReachTheDeveloper() {
        PermissionReply push = now(policy.ask(F, ask("shell", "fullCommandText", "git push origin main")));
        assertThat(push.kind()).isEqualTo(PermissionReply.Kind.REJECT);
        assertThat(push.feedback()).startsWith(PermissionPolicy.REFUSED);

        PermissionReply advance = now(policy.ask(F, ask("shell", "fullCommandText", "aisdlc state advance")));
        assertThat(advance.kind()).isEqualTo(PermissionReply.Kind.REJECT);
        assertThat(advance.feedback()).startsWith(PermissionPolicy.REFUSED + GuardToolGate.HUMAN_ONLY);

        PermissionReply url = now(policy.ask(F, ask("url", "url", "https://example.com/x")));
        assertThat(url.kind()).isEqualTo(PermissionReply.Kind.REJECT);
        assertThat(url.feedback()).contains("web tools");

        PermissionReply local = now(policy.ask(F, ask("write", "fileName",
                env.root.resolve(".aisdlc/local/guard.json").toString())));
        assertThat(local.kind()).isEqualTo(PermissionReply.Kind.REJECT);

        assertThat(broker.requests()).isEmpty();
        assertThat(seen).hasSize(4).allSatisfy(p -> {
            assertThat(p.state()).isEqualTo(PendingPermission.State.REFUSED_BY_GUARD);
            assertThat(p.note()).startsWith(PermissionPolicy.REFUSED);
        });
    }

    @Test
    void everythingElseWaitsForTheDeveloperWithNoTimeout() {
        CompletableFuture<PermissionReply> f = policy.ask(F, ask("shell", "fullCommandText",
                "aisdlc questions add --question x")).toCompletableFuture();
        assertThat(f).isNotDone();
        TestPermissions.Request r = broker.requests().get(0);
        assertThat(r.feature()).isEqualTo(F);
        assertThat(r.ask().command()).isEqualTo("aisdlc questions add --question x");
        assertThat(r.offer().scopes()).containsExactly(
                new PermissionOffer.Scope("aisdlc:questions add", "all `aisdlc questions add` calls"));
        assertThat(policy.waiting(F)).isEqualTo(1);
        assertThat(seen).singleElement().satisfies(p -> assertThat(p.state()).isEqualTo(PendingPermission.State.WAITING));

        broker.allowOnce(r);
        assertThat(f.join().kind()).isEqualTo(PermissionReply.Kind.ALLOW_ONCE);
        assertThat(policy.waiting(F)).isZero();
        assertThat(seen.get(1).state()).isEqualTo(PendingPermission.State.ALLOWED_ONCE);
        assertThat(policy.remembered(F)).isEmpty();
    }

    @Test
    void allowForTheRestOfTheRunCoversEveryCallOfThatAisdlcCommand() {
        CompletableFuture<PermissionReply> f = policy.ask(F, ask("shell", "fullCommandText",
                "aisdlc questions add --question a")).toCompletableFuture();
        TestPermissions.Request r = broker.requests().get(0);
        assertThat(r.offer().scopes()).extracting(PermissionOffer.Scope::label)
                .containsExactly("all `aisdlc questions add` calls");
        broker.allowForRun(r, "aisdlc:questions add");
        assertThat(f.join().kind()).isEqualTo(PermissionReply.Kind.ALLOW_ONCE);
        assertThat(seen.get(1).state()).isEqualTo(PendingPermission.State.ALLOWED_FOR_RUN);
        assertThat(seen.get(1).note()).isEqualTo("all `aisdlc questions add` calls");

        PermissionReply again = now(policy.ask(F, ask("shell", "commandText", "aisdlc  questions add --question b")));
        assertThat(again.kind()).isEqualTo(PermissionReply.Kind.ALLOW_ONCE);
        assertThat(seen.get(2).state()).isEqualTo(PendingPermission.State.ALLOWED_BY_CHOICE);
        assertThat(seen.get(2).note()).isEqualTo(PermissionPolicy.BY_CHOICE);
        assertThat(broker.requests()).hasSize(1);

        // not the same command, or more than one command: the developer again
        policy.ask(F, ask("shell", "fullCommandText", "aisdlc questions add --question c; git status"));
        policy.ask(F, ask("shell", "fullCommandText", "aisdlc status"));
        assertThat(broker.requests()).hasSize(3);
        assertThat(broker.requests().get(1).offer().scopes()).extracting(PermissionOffer.Scope::key)
                .containsExactly("shell:aisdlc questions add --question c; git status");
    }

    @Test
    void anyOtherShellCommandIsCoveredOnlyExactlyWithWhitespaceFolded() {
        policy.ask(F, ask("shell", "fullCommandText", "git   status --short"));
        TestPermissions.Request r = broker.requests().get(0);
        assertThat(r.offer().scopes()).singleElement().satisfies(s -> {
            assertThat(s.key()).isEqualTo("shell:git status --short");
            assertThat(s.label()).isEqualTo("the command `git status --short`, exactly");
        });
        broker.allowForRun(r, "shell:git status --short");
        assertThat(now(policy.ask(F, ask("shell", "fullCommandText", " git status\t--short "))).allowed()).isTrue();
        policy.ask(F, ask("shell", "fullCommandText", "git status"));
        assertThat(broker.requests()).hasSize(2);
    }

    @Test
    void writeAndReadOfferTheFileOrTheWholeRepo() {
        Path file = env.featureDir().resolve("working-notes.md"); // the griller may edit only in its feature folder (notes.md is jar-owned, slice 2)
        policy.ask(F, ask("write", "fileName", file.toString()));
        TestPermissions.Request w = broker.requests().get(0);
        assertThat(w.offer().scopes()).extracting(PermissionOffer.Scope::label)
                .containsExactly("the file `docs/aisdlc/order-status/working-notes.md`", "every file inside the repo");
        broker.allowForRun(w, "write:repo");
        assertThat(now(policy.ask(F, ask("write", "path", "docs/aisdlc/order-status/more.md"))).allowed()).isTrue();
        assertThat(broker.requests()).hasSize(1);

        policy.ask(F, ask("read", "path", "README.md"));
        TestPermissions.Request rd = broker.requests().get(1);
        assertThat(rd.offer().scopes()).extracting(PermissionOffer.Scope::label)
                .containsExactly("the path `README.md`", "every path inside the repo");
        broker.allowForRun(rd, rd.offer().scopes().get(0).key());
        assertThat(now(policy.ask(F, ask("read", "path", env.root.resolve("README.md").toString()))).allowed()).isTrue();
        policy.ask(F, ask("read", "path", "pom.xml"));
        assertThat(broker.requests()).hasSize(3);

        // outside the repo: the file only
        assertThat(PermissionPolicy.scopes(ask("write", "path", tmp.resolve("outside/C.java").toString()), env.root))
                .singleElement().satisfies(sc -> assertThat(sc.label()).startsWith("the file `"));
        assertThat(PermissionPolicy.scopes(ask("write"), env.root)).isEmpty();
    }

    @Test
    void mcpAndOtherKindsAreAllowedOnceOnly() {
        policy.ask(F, ask("mcp", "toolName", "jira-search", "serverName", "jira"));
        policy.ask(F, ask("custom-tool", "toolName", "x"));
        assertThat(broker.requests()).hasSize(2).allSatisfy(r -> {
            assertThat(r.offer().scopes()).isEmpty();
            assertThat(r.offer().offersRun()).isFalse();
        });
    }

    @Test
    void theRunsChoicesAreDroppedWhenItEnds() {
        policy.ask(F, ask("shell", "fullCommandText", "aisdlc status"));
        broker.allowForRun(broker.requests().get(0), "aisdlc:status");
        CompletableFuture<PermissionReply> waiting = policy.ask(F, ask("shell", "fullCommandText", "git log -1"))
                .toCompletableFuture();
        assertThat(policy.remembered(F)).containsExactly("aisdlc:status");

        policy.runEnded(F);
        assertThat(policy.remembered(F)).isEmpty();
        assertThat(waiting.join().kind()).isEqualTo(PermissionReply.Kind.REJECT);
        assertThat(broker.runsEnded()).containsExactly(F);

        policy.ask(F, ask("shell", "fullCommandText", "aisdlc status"));
        assertThat(broker.requests()).hasSize(3);
        // a scope chosen on a request of the ended run is not kept
        broker.allowForRun(broker.requests().get(1), "shell:git log -1");
        assertThat(policy.remembered(F)).isEmpty();
    }

    @Test
    void everyFailureRejects() {
        PermissionPolicy throwing = new PermissionPolicy(env.root, env.clock, (f, a, o) -> {
            throw new IllegalStateException("boom");
        }, null);
        assertThat(now(throwing.ask(F, ask("shell", "fullCommandText", "git status"))).feedback())
                .isEqualTo(PermissionPolicy.FAILED);
        PermissionPolicy nothing = new PermissionPolicy(env.root, env.clock, (f, a, o) -> null, null);
        assertThat(now(nothing.ask(F, ask("shell", "fullCommandText", "git status"))).kind())
                .isEqualTo(PermissionReply.Kind.REJECT);
        PermissionPolicy failing = new PermissionPolicy(env.root, env.clock,
                (f, a, o) -> CompletableFuture.failedFuture(new IllegalStateException("x")), null);
        assertThat(now(failing.ask(F, ask("shell", "fullCommandText", "git status"))).kind())
                .isEqualTo(PermissionReply.Kind.REJECT);
        PermissionPolicy nullReply = new PermissionPolicy(env.root, env.clock,
                (f, a, o) -> CompletableFuture.completedFuture(null), null);
        assertThat(now(nullReply.ask(F, ask("shell", "fullCommandText", "git status"))).kind())
                .isEqualTo(PermissionReply.Kind.REJECT);
        PermissionPolicy badGuard = new PermissionPolicy(env.root, env.clock, broker, null, root -> {
            throw new IllegalStateException("cannot read guard.json");
        });
        assertThat(now(badGuard.ask(F, ask("shell", "fullCommandText", "git status"))).kind())
                .isEqualTo(PermissionReply.Kind.REJECT);
        assertThat(now(policy.ask(F, null)).kind()).isEqualTo(PermissionReply.Kind.REJECT);
        assertThat(broker.requests()).isEmpty();
    }

    @Test
    void nobodyAvailableIsPassedOn() {
        CompletableFuture<PermissionReply> f = policy.ask(F, ask("shell", "fullCommandText", "git status"))
                .toCompletableFuture();
        broker.requests().get(0).reply().complete(PermissionReply.userNotAvailable());
        assertThat(f.join().kind()).isEqualTo(PermissionReply.Kind.USER_NOT_AVAILABLE);
        assertThat(seen.get(seen.size() - 1).state()).isEqualTo(PendingPermission.State.NOT_AVAILABLE);
    }

    @Test
    void theGuardSeesTheToolEachKindStandsFor() {
        assertThat(PermissionPolicy.toolName(ask("shell"))).isEqualTo("powershell");
        assertThat(PermissionPolicy.toolName(ask("write"))).isEqualTo("edit");
        assertThat(PermissionPolicy.toolName(ask("read"))).isEqualTo("view");
        assertThat(PermissionPolicy.toolName(ask("url"))).isEqualTo("web_fetch");
        assertThat(PermissionPolicy.toolName(ask("mcp", "toolName", "jira-search"))).isEqualTo("jira-search");
        String json = policy.hookJson(ask("shell", "fullCommandText", "git status"));
        assertThat(Json.parse(json).fieldNames()).toIterable()
                .containsExactly("sessionId", "timestamp", "cwd", "toolName", "toolArgs");
        assertThat(Json.parse(json).path("toolArgs").path("command").asText()).isEqualTo("git status");
    }

    @Test
    void anAisdlcCallIsOneCommandWithItsCommandWords() {
        assertThat(PermissionPolicy.aisdlcCommand("aisdlc test --task P1-T2")).isEqualTo("test");
        assertThat(PermissionPolicy.aisdlcCommand("aisdlc.cmd questions add --question x")).isEqualTo("questions add");
        assertThat(PermissionPolicy.aisdlcCommand("aisdlc review record --severity blocking --title \"Long id\""))
                .isEqualTo("review record");
        assertThat(PermissionPolicy.aisdlcCommand("aisdlc check clarifications GQ-001")).isEqualTo("check clarifications");
        assertThat(PermissionPolicy.aisdlcCommand("aisdlc test && git push")).isNull();
        assertThat(PermissionPolicy.aisdlcCommand("aisdlc")).isNull();
        assertThat(PermissionPolicy.aisdlcCommand("aisdlcx test")).isNull();
        assertThat(RepoContext.class).isNotNull();
    }

    /** B-20 (review finding B1): what a remembered "all `aisdlc test` calls" must never cover. */
    @Test
    void aScopeNeverCoversASecondCommandAnExpressionARedirectionOrAnotherProgram() {
        for (String c : List.of("aisdlc test\nRemove-Item -Recurse -Force src", "aisdlc test\r\nRemove-Item x",
                "aisdlc test $(Remove-Item -Recurse -Force src)", "aisdlc test (python C:\\temp\\x.py)",
                "aisdlc test > C:\\Users\\dev\\.gitconfig", "aisdlc test < in.txt", "aisdlc test `whoami`",
                "aisdlc test @(java -version)", "aisdlc test {x}", "aisdlc test; git push", "aisdlc test | Out-File x",
                ".\\aisdlc.cmd test", "C:\\temp\\evil\\aisdlc.ps1 test", "C:/u/bin/aisdlc.cmd test",
                "java -jar .\\aisdlc-evil.jar test", "java -jar C:/u/bin/aisdlc.jar test", "aisdlc test \u2028Remove-Item x",
                "aisdlc test caf\u00e9")) {
            assertThat(PermissionPolicy.aisdlcCommand(c)).as(c).isNull();
        }
    }

    @Test
    void aCommandOfSeveralLinesIsAllowedOnceOnly() {
        assertThat(PermissionPolicy.scopes(ask("shell", "fullCommandText", "aisdlc test OrderStatusTest\nRemove-Item -Recurse src"), env.root)).isEmpty();
        assertThat(PermissionPolicy.scopes(ask("shell", "fullCommandText", "git status\u2028Remove-Item x"), env.root)).isEmpty();
        assertThat(PermissionPolicy.scopes(ask("shell", "fullCommandText", "git status   --short"), env.root)).singleElement()
                .satisfies(s -> assertThat(s.key()).isEqualTo("shell:git status --short"));
        assertThat(PermissionPolicy.scopes(ask("shell", "fullCommandText", "aisdlc test OrderStatusTest"), env.root)).singleElement()
                .satisfies(s -> assertThat(s.key()).isEqualTo("aisdlc:test"));
        // a remembered "all aisdlc test calls" does not cover the injected forms
        assertThat(PermissionPolicy.scopes(ask("shell", "fullCommandText", "aisdlc test $(Remove-Item src)"), env.root)).extracting(PermissionOffer.Scope::key).doesNotContain("aisdlc:test");
        assertThat(PermissionPolicy.scopes(ask("shell", "fullCommandText", ".\\aisdlc.cmd test"), env.root)).extracting(PermissionOffer.Scope::key).doesNotContain("aisdlc:test");
    }

    private PermissionPolicy withReads(String... askFirst) {
        ReadRule rule = new ReadRule(true, List.of(askFirst), dir -> List.of());
        return new PermissionPolicy(env.root, env.clock, broker, (f, p) -> seen.add(p), () -> rule);
    }

    /** D-082: the developer is not asked for a read inside the repo; a write and a command still ask. */
    @Test
    void aReadInsideTheRepoIsAllowedByTheRuleAndRecordedAsThat() {
        policy = withReads(".env");
        assertThat(now(policy.ask(F, ask("read", "path", env.root.resolve("pom.xml").toString()))).kind())
                .isEqualTo(PermissionReply.Kind.ALLOW_ONCE);
        assertThat(broker.requests()).isEmpty();
        assertThat(seen).singleElement().satisfies(p -> {
            assertThat(p.state()).isEqualTo(PendingPermission.State.ALLOWED_BY_RULE);
            assertThat(p.note()).isEqualTo(PermissionPolicy.BY_RULE);
        });
        assertThat(policy.remembered(F)).isEmpty();
        policy.ask(F, ask("write", "fileName", env.root.resolve("docs/aisdlc/" + F + "/x.md").toString()));
        policy.ask(F, ask("shell", "fullCommandText", "aisdlc status"));
        policy.ask(F, ask("read", "path", tmp.resolve("elsewhere.txt").toString()));
        assertThat(broker.requests()).hasSize(3);
    }

    @Test
    void aFileThatAlwaysAsksIsNeverCoveredByTheWholeRepo() {
        // the developer chose the whole repo while every read asked
        CompletableFuture<PermissionReply> all = policy.ask(F, ask("read", "path", "pom.xml")).toCompletableFuture();
        broker.allowForRun(broker.requests().get(0), "read:repo");
        assertThat(all.join().kind()).isEqualTo(PermissionReply.Kind.ALLOW_ONCE);

        policy = new PermissionPolicy(env.root, env.clock, broker, null, () -> new ReadRule(false, List.of(".env"), dir -> List.of()));
        policy.ask(F, ask("read", "path", "pom.xml"));
        broker.allowForRun(broker.requests().get(1), "read:repo");
        assertThat(now(policy.ask(F, ask("read", "path", "src"))).kind()).isEqualTo(PermissionReply.Kind.ALLOW_ONCE);
        policy.ask(F, ask("read", "path", ".env"));
        assertThat(broker.requests()).hasSize(3);
        assertThat(broker.requests().get(2).offer().scopes()).extracting(PermissionOffer.Scope::label)
                .containsExactly("the path `.env`");
    }

    @Test
    void settingsThatCannotBeReadNeverLetAReadThrough() {
        policy = new PermissionPolicy(env.root, env.clock, broker, null, () -> {
            throw new IllegalStateException("damaged");
        });
        policy.ask(F, ask("read", "path", "pom.xml"));
        assertThat(broker.requests()).hasSize(1);
    }
}
