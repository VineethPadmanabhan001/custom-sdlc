package aisdlc.ui.web.evidence;

import static aisdlc.ui.TestUi.signedInGet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import aisdlc.build.BuildStore;
import aisdlc.build.PrecheckResult;
import aisdlc.build.TestRunResult;
import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import aisdlc.engine.BuildFakes;
import aisdlc.engine.TestEnv;
import aisdlc.runner.UsageLine;
import aisdlc.runner.UsageRecorder;
import aisdlc.ui.PageCollector;
import aisdlc.ui.TestUi;
import aisdlc.ui.UiApplication;
import aisdlc.ui.security.ServerPort;
import aisdlc.ui.security.SessionCookies;
import aisdlc.ui.web.features.WebFixture;
import java.net.URI;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The stage record on a real page, and the proofs it links to (UI redesign, step 4): each proof comes from the feature's own
 * records, an ID that is not in them is a 404 whatever it looks like, and stored text comes out escaped.
 */
@SpringBootTest(classes = {UiApplication.class, WebFixture.Config.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class EvidencePagesTest {

    static final String F = TestEnv.FEATURE;
    static final String BRIEF = "0123456789abcdef";
    static final String EVIL = "<script>alert(1)</script>";
    static final String EVIL_OUT = "&lt;script&gt;alert(1)&lt;/script&gt;";

    @RegisterExtension
    static final PageCollector PAGES = new PageCollector("feature", "any");

    @Autowired
    MockMvc mvc;
    @Autowired
    ServerPort port;
    @Autowired
    SessionCookies cookies;
    @Autowired
    TestUi.Fixture fixture;

    @TempDir
    Path tmp;

    private String cookie;
    private TestEnv env;
    private String base;

    @BeforeEach
    void setUp() throws Exception {
        cookie = cookies.issue();
        WebFixture.install(fixture.home);
        env = new TestEnv(tmp, true);
        env.start("full");
        WebFixture.listRepos(fixture.home, env.root);
        base = "/r/" + WebFixture.id(env.root) + "/f/" + F;
    }

    @AfterEach
    void tearDown() {
        WebFixture.listRepos(fixture.home);
    }

    private String page(String path) throws Exception {
        return PAGES.keep(path, mvc.perform(signedInGet(path, port.get(), cookie)).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString());
    }

    private void missing(String path) throws Exception {
        int got = mvc.perform(signedInGet("/", port.get(), cookie).with(r -> {
            URI u = URI.create(path);
            r.setRequestURI(u.getRawPath());
            r.setPathInfo(u.getPath());
            return r;
        })).andReturn().getResponse().getStatus();
        assertThat(got).as(path).isIn(400, 404);
    }

    private static Map<String, Object> detail(Object... kv) {
        Map<String, Object> d = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            d.put((String) kv[i], kv[i + 1]);
        }
        return d;
    }

    /** A phase 1 in the build: task 1 done on its second attempt, with the proofs a real run leaves. */
    private void built() throws Exception {
        TextFiles.write(env.featureDir().resolve("plan.md"), BuildFakes.plan(false));
        env.setStage(8);
        TextFiles.write(env.engine.paths().briefFile(BRIEF), "# Brief\n\nDo P1-T1. " + EVIL + "\n");
        String start = env.git.run("rev-parse", "HEAD").out().strip();
        TextFiles.write(env.root.resolve("src/main/java/Status.java"), "class Status {} // " + EVIL + "\n");
        env.git.run("add", "src/main/java/Status.java");
        env.git.run("commit", "-q", "-m", "P1-T1");
        String commit = env.git.run("rev-parse", "HEAD").out().strip();

        BuildStore store = new BuildStore(env.engine.paths());
        PrecheckResult red = new PrecheckResult();
        red.id = "PC-0001";
        red.at = "2026-12-14T10:05:00Z";
        red.feature = F;
        red.work = "P1-T1";
        red.attempt = 1;
        red.result = PrecheckResult.RED;
        red.tests.run = 3;
        red.tests.failed = 1;
        red.failure = new PrecheckResult.Failure();
        red.failure.summary = "1 of 3 tests failed " + EVIL;
        red.failure.excerpt = "expected: 200 but was: 500";
        store.write(red);
        TestRunResult t = new TestRunResult();
        t.id = "T-0001";
        t.at = "2026-12-14T10:03:00Z";
        t.selector = "StatusTest";
        t.result = "red";
        t.expectFail = true;
        t.work = "P1-T1";
        t.tests.add(new TestRunResult.TestCase("StatusTest#known", TestRunResult.FAILED, EVIL));
        store.write(F, t);

        env.engine.store().update(F, s -> {
            s.phase = 1;
            FeatureState.Phase p = new FeatureState.Phase();
            p.id = "P1";
            p.title = "Contract tests and the order lookup";
            p.branch = "aisdlc/order-status/p1";
            s.phases.add(p);
            FeatureState.Work w = new FeatureState.Work();
            w.kind = "task";
            w.phase = "P1";
            w.status = "done";
            w.finishedBy = "aisdlc:builder";
            w.startCommit = start;
            w.commit = commit;
            for (int i = 1; i <= 2; i++) {
                FeatureState.Attempt a = new FeatureState.Attempt();
                a.n = i;
                a.step = "S-" + i;
                a.agent = "aisdlc:builder";
                a.model = "claude-sonnet-5.5";
                a.issuedAt = "2026-12-14T10:0" + i + ":00Z";
                a.result = i == 1 ? "red" : "green";
                a.counted = true;
                a.precheck = i == 1 ? "PC-0001" : null;
                a.ref = i == 1 ? "refs/aisdlc/attempts/order-status/P1-T1/1" : null;
                a.summary = i == 1 ? "1 of 3 tests failed" : null;
                w.attempts.add(a);
            }
            s.work.put("P1-T1", w);
            s.record(env.clock, "step.issued", detail("id", "S-1", "kind", "agent", "agent", "aisdlc:builder", "stage", 8,
                    "work", "P1-T1", "brief", ".aisdlc/local/briefs/" + BRIEF + ".md"));
            s.record(env.clock, "step.reported", detail("id", "S-1"));
            s.record(env.clock, "attempt.failed", detail("work", "P1-T1", "attempt", 1, "result", "red"));
        });
        new UsageRecorder(env.engine.paths()).record(new UsageLine("2026-12-14T10:05:00Z", F, 8, "S-1", "P1-T1",
                "aisdlc:builder", "sdk-1", "claude-sonnet-5.5", 0, 0, 0, 0, 0, 0, null, 1, 95_000, "ui", "idle"));
    }

    @Test
    void theStageRecordTellsWhatTheStageReadDidAndMade() throws Exception {
        built();
        String html = page(base + "/stages/8");
        String record = html.substring(html.indexOf("id=\"stage-record\""));
        assertThat(record).contains("Read as input", "plan.md", "What happened",
                "Builder run 1, on P1-T1: wrote a test and the code.", "claude-sonnet-5.5, 1 min 35 s",
                "href=\"" + base + "/briefs/" + BRIEF + "\"", "href=\"" + base + "/runs/S-1\"",
                "href=\"" + base + "/attempts/P1-T1/1\"", "href=\"" + base + "/checks/PC-0001\"",
                "Ran the full check PC-0001: red.", "Produced", "1 failed attempt", "Check before moving on",
                "AI use in this stage", "1 agent run, claude-sonnet-5.5", "See usage and cost");
        // why the task took two attempts (mock-up 4)
        assertThat(html).contains("Why P1-T1 took 2 attempts", "PC-0001 red", "1 of 3 tests failed");
        // the stage list says what a stage came to (gap G9)
        assertThat(html).containsPattern("Phase 1: \\d of \\d tasks? done");
        // a stage the feature has not reached has no record
        assertThat(page(base + "/stages/11")).doesNotContain("id=\"stage-record\"");
    }

    @Test
    void everyStageAFeatureHasBeenThroughHasItsRecord() throws Exception {
        built();
        env.engine.store().update(F, s -> {
            s.stage = 12;
            s.record(env.clock, "state.advance", detail("from", 0));
            for (int i = 1; i <= 11; i++) {
                s.record(env.clock, "state.advance", detail("from", i));
            }
        });
        for (int i = 1; i <= 12; i++) {
            String html = page(base + "/stages/" + i);
            assertThat(html).as("stage " + i).contains("id=\"stage-record\"", "What happened");
            if (i < 12) {
                assertThat(html).as("stage " + i).contains("Went on from " + aisdlc.ui.web.stages.StageTexts.name(i),
                        "Checks when the stage closed");
            }
        }
        // a document leads to the page that shows it, except on that page
        assertThat(page(base + "/stages/7")).contains("href=\"" + base + "/stages/6\">plan.md</a>");
        assertThat(page(base + "/stages/6")).doesNotContain(">plan.md</a>");
    }

    @Test
    void aFinishedStageShowsWhatItsCheckSaidThenAndTheDecisions() throws Exception {
        env.engine.store().update(F, s -> {
            s.stage = 4;
            s.record(env.clock, "state.advance", detail("from", 0));
            s.record(env.clock, "state.advance", detail("from", 1));
            s.record(env.clock, "state.skip", detail("stage", 2, "reason", "no contract " + EVIL));
            s.skipped.add(new FeatureState.Skip(2, "no contract " + EVIL, env.clock.iso()));
            s.overrides.add(new FeatureState.Override(3, "exit check of stage 3 (contract-check): 2 differences", EVIL,
                    env.clock.iso()));
            s.record(env.clock, "state.advance", detail("from", 3, "overridden", true));
        });
        String one = page(base + "/stages/1");
        assertThat(one).contains("Checks when the stage closed", "There is an input, and you have said the inputs are complete.",
                "Started the feature: full workflow.");
        String two = page(base + "/stages/2");
        assertThat(two).contains("This stage was skipped.", "Decisions by people", "Skip, ").contains(EVIL_OUT)
                .doesNotContain(EVIL).doesNotContain("Checks when the stage closed");
        String three = page(base + "/stages/3");
        assertThat(three).contains("Checks when the stage closed", "2 differences", "Override, ", "Your reason: " + EVIL_OUT)
                .doesNotContain(EVIL);
    }

    @Test
    void aRebuiltFeatureSaysThatItsRecordStartsThere() throws Exception {
        env.engine.store().update(F, s -> {
            s.stage = 4;
            s.history.clear();
            s.rebuiltAt = env.clock.iso();
            s.record(env.clock, "state.rebuilt", detail("stage", 4));
        });
        assertThat(page(base + "/stages/3")).contains("The state was rebuilt on ", "What happened before is lost.",
                "Nothing yet.");
    }

    @Test
    void eachProofOpensAndComesOutEscaped() throws Exception {
        built();
        String brief = page(base + "/briefs/" + BRIEF);
        assertThat(brief).contains("Brief of builder run 1, on P1-T1", "Do P1-T1. " + EVIL_OUT, "Back to Build",
                "href=\"" + base + "/stages/8?phase=P1\"").doesNotContain(EVIL);
        String check = page(base + "/checks/PC-0001");
        assertThat(check).contains("Check PC-0001", "What failed", "expected: 200 but was: 500", "3 run, 1 failed, 0 skipped",
                "P1-T1, attempt 1", EVIL_OUT).doesNotContain(EVIL);
        String tests = page(base + "/tests/T-0001");
        assertThat(tests).contains("Test run T-0001", "StatusTest#known", "It expected the test to fail", EVIL_OUT)
                .doesNotContain(EVIL);
        String change = page(base + "/attempts/P1-T1/2");
        assertThat(change).contains("Attempt 2 on P1-T1", "src/main/java/Status.java", "+class Status {}",
                "so the tool committed it", EVIL_OUT).doesNotContain(EVIL);
        // its ref is in the state but not in this clone
        assertThat(page(base + "/attempts/P1-T1/1")).contains("not in this clone of the repo any more");
        String run = page(base + "/runs/S-1");
        assertThat(run).contains("Builder run 1, on P1-T1, step by step", "This run was made from a terminal");
    }

    @Test
    void aBriefThatIsGoneSaysSo() throws Exception {
        built();
        java.nio.file.Files.delete(env.engine.paths().briefFile(BRIEF));
        assertThat(page(base + "/briefs/" + BRIEF)).contains("The brief is no longer on this machine.");
    }

    @Test
    void anIdThatIsNotInTheFeaturesRecordsIsNotFound() throws Exception {
        built();
        // a brief file that exists, but no run of this feature was given it
        TextFiles.write(env.engine.paths().briefFile("fedcba9876543210"), "another feature's brief");
        for (String path : List.of("/briefs/fedcba9876543210", "/briefs/0123", "/briefs/..%2f..%2forder-status.json",
                "/briefs/%2e%2e", "/runs/S-9", "/runs/..%5c..%5cguard", "/checks/PC-9999", "/checks/..%2forder-status",
                "/checks/PC-0001.json", "/tests/T-9999", "/tests/..%2f..%2fguard", "/attempts/P1-T1/3", "/attempts/P1-T1/0",
                "/attempts/P1-T9/1", "/attempts/--output=x/1", "/attempts/P1-T1/..%2f1")) {
            missing(base + path);
        }
    }

    /** A page only looks: the planner may be writing the plan while a developer has its page open. */
    @Test
    void aStagePageNeverWritesTheState() throws Exception {
        TextFiles.write(env.featureDir().resolve("plan.md"), BuildFakes.plan(false));
        env.engine.store().update(F, s -> s.phases.clear());
        for (int stage = 1; stage <= 12; stage++) {
            env.setStage(stage);
            String before = TextFiles.read(env.engine.paths().stateFile(F));
            mvc.perform(signedInGet(base + "/stages/" + stage, port.get(), cookie)).andExpect(status().isOk());
            assertThat(TextFiles.read(env.engine.paths().stateFile(F))).as("stage " + stage).isEqualTo(before);
        }
    }

    @Test
    void aRunOfTheUiWhoseSessionNeverOpenedIsNotCalledATerminalRun() throws Exception {
        env.setStage(4);
        env.engine.store().update(F, s -> {
            s.record(env.clock, "run.started", detail("id", "R-1", "frontEnd", "ui"));
            s.record(env.clock, "step.issued", detail("id", "S-ui", "kind", "agent", "agent", "aisdlc:griller", "stage", 4));
            s.record(env.clock, "run.started", detail("id", "R-2", "frontEnd", "cli"));
            s.record(env.clock, "step.issued", detail("id", "S-cli", "kind", "agent", "agent", "aisdlc:griller", "stage", 4));
        });
        assertThat(page(base + "/runs/S-ui")).contains("Copilot never opened a session for this run")
                .doesNotContain("made from a terminal");
        assertThat(page(base + "/runs/S-cli")).contains("made from a terminal");
    }

    @Test
    void aRemovedLineThatLooksLikeAHeaderIsStillAChange() {
        String diff = "diff --git a/x.sql b/x.sql\nindex 1..2 100644\n--- a/x.sql\n+++ b/x.sql\n@@ -1,2 +1,2 @@\n--- an old remark\n"
                + "+++ a new one\n same\ndiff --git a/y b/y\n--- a/y\n+++ b/y\n@@ -1 +1 @@\n-a\n+b";
        assertThat(Evidence.DiffLine.of(diff)).extracting(Evidence.DiffLine::kind).containsExactly("file", "file", "file", "file",
                "hunk", "del", "add", "same", "file", "file", "file", "hunk", "del", "add");
    }
}
