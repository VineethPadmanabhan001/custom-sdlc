package aisdlc.ui.web.documents;

import static aisdlc.ui.TestUi.signedInGet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import aisdlc.engine.BuildFakes;
import aisdlc.engine.GatherInputs;
import aisdlc.engine.StartService;
import aisdlc.engine.TestEnv;
import aisdlc.questions.Notes;
import aisdlc.ui.PageCollector;
import aisdlc.ui.TestUi;
import aisdlc.ui.UiApplication;
import aisdlc.ui.security.ServerPort;
import aisdlc.ui.security.SessionCookies;
import aisdlc.ui.web.features.WebFixture;
import java.net.URI;
import java.nio.file.Path;
import java.util.List;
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
 * The Documents tab (UI redesign, step 7): the feature's documents with the stage that made each, one selected with its
 * history, and each one's text on a read-only page. An address names an ID of the list; nothing else opens a file.
 */
@SpringBootTest(classes = {UiApplication.class, WebFixture.Config.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DocumentsControllerTest {

    static final String F = TestEnv.FEATURE;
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

    @Test
    void aFeatureWithoutADocumentSaysSo() throws Exception {
        assertThat(page(base + "/documents")).contains("aria-current=\"page\">Documents</a>", "No document yet.",
                "Kept on this machine only").doesNotContain("id=\"selected\"");
    }

    @Test
    void eachDocumentHasItsStageItsWriterItsStateAndItsFingerprint() throws Exception {
        env.ingest();
        env.pin();
        env.checkContract();
        new GatherInputs(env.engine).noteAdd(F, "Use the shared library. " + EVIL, Notes.UI);
        env.questions().add(List.of(TestEnv.q("Which name?", "developer", false, "low")));
        TextFiles.write(env.featureDir().resolve("plan.md"), BuildFakes.plan(false));
        env.setStage(7);
        String html = page(base + "/documents");
        assertThat(html).contains("design/design.md", "Your design document as text, in 13 sections", "1 Gather inputs",
                "contract/orders-api.yaml", ">Pinned<", "findings.md", "8 differences between design and contract", "notes.md",
                "Your direction: 1 note", "questions.md", "0 answered, 1 open", "plan.md", "Not locked yet", "reports/plan.md",
                "Not written yet").containsPattern("<td class=\"mono\">[0-9a-f]{7}</td>");
        // the plan is selected without asking; another one by its link
        assertThat(html).contains("id=\"selected\"", "The phases and tasks the build follows.", "href=\"" + base + "/stages/6\">Open</a>");
        String design = page(base + "/documents?doc=design");
        assertThat(design).contains("The text the tool made from your design.", "Added the design document.",
                "href=\"" + base + "/documents/design\">Open</a>", "Used by");
        // a name that is not in the list selects the default, and reaches no file
        assertThat(page(base + "/documents?doc=..%2F..%2Fpom.xml")).contains("The phases and tasks the build follows.");
    }

    @Test
    void thePlanReviewIsADocumentOfThePlanStageThatWarns() throws Exception {
        // D-095
        TextFiles.write(env.featureDir().resolve("plan.md"), BuildFakes.plan(false));
        aisdlc.engine.ReviewFindings f = new aisdlc.engine.ReviewFindings(aisdlc.engine.ReviewFindings.PLAN);
        aisdlc.engine.ReviewFindings.Round r = new aisdlc.engine.ReviewFindings.Round();
        r.n = 1;
        r.at = "2026-12-26T10:00:00Z";
        r.agent = "aisdlc:reviewer";
        r.step = "S-0007";
        f.rounds.add(r);
        aisdlc.engine.ReviewFindings.Finding x = new aisdlc.engine.ReviewFindings.Finding();
        x.id = "PF-001";
        x.round = 1;
        x.severity = aisdlc.engine.ReviewFindings.BLOCKING;
        x.title = "The lookup comes after its caller " + EVIL;
        x.detail = "P1-T2 calls a class that P2-T1 writes.";
        x.task = "P1-T2";
        f.findings.add(x);
        f.write(env.engine.paths(), F);
        env.setStage(7);
        String html = page(base + "/documents?doc=plan-review");
        assertThat(html).contains("reviews/plan-review.md", "Plan review: 1 finding to read with the plan", "Reviewer agent",
                "For you to decide", "they never stop the workflow", "6 Plan gives it to the planner once.");
        assertThat(page(base + "/documents/plan-review")).contains("PF-001", "The lookup comes after its caller " + EVIL_OUT,
                "Severity: blocking").doesNotContain(EVIL);
    }

    /** A quick change has no plan pull request: its one report is named after its one branch (seen with real agents). */
    @Test
    void aQuickChangeHasOneReportAndItsRecordComesFromThePlanStage() throws Exception {
        TestEnv quick = new TestEnv(tmp.resolve("quick"), true);
        TextFiles.write(quick.featureDir().resolve("quick-description.txt"), "Warn when a carrier call is slow.\n");
        new StartService(quick.engine).start(F, "quick", quick.featureDir().resolve("quick-description.txt"), "no");
        TextFiles.write(quick.featureDir().resolve("plan.md"), BuildFakes.plan(false));
        TextFiles.write(quick.featureDir().resolve("clarifications.md"), "# Clarifications\n\n## Technical requirements\n\nNone.\n");
        quick.engine.store().update(F, s -> {
            FeatureState.Phase p = new FeatureState.Phase();
            p.id = "P1";
            s.phases.add(p);
            s.phase = 1;
            s.documents.plan.lockedAt = quick.clock.iso();
        });
        quick.setStage(10);
        TextFiles.write(quick.engine.paths().auditReport(F, "plan"), "# Report\n");
        WebFixture.listRepos(fixture.home, quick.root);
        String b = "/r/" + WebFixture.id(quick.root) + "/f/" + F;
        assertThat(page(b + "/documents")).contains("reports/plan.md", "Audit report for the pull request", "It was locked when the build "
                + "started", "8 Build and 9 Code review read it.").doesNotContain("reports/p1.md", "Audit report for the plan");
        assertThat(page(b + "/documents?doc=clarifications")).containsPattern("(?s)clarifications\\.md.{0,400}?6 Plan");
    }

    @Test
    void aDocumentOpensReadOnlyAndEscaped() throws Exception {
        env.ingest();
        new GatherInputs(env.engine).noteAdd(F, "Use the shared library. " + EVIL, Notes.UI);
        String notes = page(base + "/documents/notes");
        assertThat(notes).contains("Use the shared library. " + EVIL_OUT, "Back to Documents", "Add only", "Written by").doesNotContain(EVIL)
                .doesNotContain("<textarea");
        assertThat(page(base + "/documents/design")).contains("Your design document as text", "Fixed");
    }

    @Test
    void aLockedDocumentShowsItsHistoryAndWhyItIsLocked() throws Exception {
        TextFiles.write(env.featureDir().resolve("plan.md"), BuildFakes.plan(false));
        env.setStage(8);
        env.engine.store().update(F, s -> {
            s.documents.plan.lockedAt = env.clock.iso();
            s.documents.plan.acceptedBlob = "5d1c7aa000000000000000000000000000000000";
            s.record(env.clock, "documents.locked", new java.util.LinkedHashMap<>(java.util.Map.of("docs", List.of("plan.md"))));
            s.record(env.clock, "report.committed", new java.util.LinkedHashMap<>(java.util.Map.of("file",
                    "docs/aisdlc/order-status/reports/plan.md", "commit", "abcdef0123")));
        });
        String html = page(base + "/documents");
        String selected = html.substring(html.indexOf("id=\"selected\""));
        assertThat(selected).contains(">Locked<", "It was locked when its pull request went out", "Locked plan.md.")
                .as("another document's entry").doesNotContain("Wrote the audit report");
        assertThat(html).contains("5d1c7aa");
    }

    /** Two versions of the record, kept as the step engine keeps them. */
    private void twoVersions() {
        Path file = env.featureDir().resolve("clarifications.md");
        for (int i = 1; i <= 2; i++) {
            TextFiles.write(file, "# Clarifications\n\nkept line\nversion " + i + " " + EVIL + "\n");
            String blob = env.git.run("hash-object", "-w", "--", env.engine.paths().rel(file)).out().strip();
            int n = i;
            env.engine.store().update(F, s -> {
                java.util.Map<String, Object> issued = new java.util.LinkedHashMap<>();
                issued.put("id", "S-" + n);
                issued.put("kind", "agent");
                issued.put("stage", 5);
                issued.put("agent", "aisdlc:griller");
                s.record(env.clock, "step.issued", issued);
                s.record(env.clock, "step.reported", new java.util.LinkedHashMap<>(java.util.Map.of("id", "S-" + n)));
                java.util.Map<String, Object> d = new java.util.LinkedHashMap<>();
                d.put("document", "clarifications.md");
                d.put("version", n);
                d.put("blob", blob);
                d.put("step", "S-" + n);
                s.record(env.clock, "document.written", d);
            });
        }
    }

    @Test
    void twoVersionsAreComparedAndTheRunThatMadeTheLaterOneLeadsThere() throws Exception {
        twoVersions();
        env.setStage(5);
        String compare = base + "/documents/clarifications/compare";
        String html = page(compare);
        assertThat(html).contains("clarifications.md: version 1 to version 2", "-version 1 " + EVIL_OUT, "+version 2 " + EVIL_OUT,
                " kept line", "class=\"del\"", "class=\"add\"", "<option value=\"1\" selected").doesNotContain(EVIL)
                .as("git's own header lines say nothing to the reader").doesNotContain("diff --git");
        assertThat(page(compare + "?from=2&to=2")).contains("The two versions are the same.");
        assertThat(page(compare + "?from=--output%3Dx&to=99")).as("a number it does not know is the last two")
                .contains("version 1 to version 2");
        assertThat(page(base + "/documents?doc=clarifications")).contains("href=\"" + compare + "\">Compare versions</a>",
                "href=\"" + compare + "?to=2\">What it changed</a>");
        assertThat(page(base + "/stages/5")).contains("Version 2.", "See what the last run changed");
    }

    @Test
    void withoutTwoVersionsThereIsNothingToCompare() throws Exception {
        TextFiles.write(env.featureDir().resolve("plan.md"), BuildFakes.plan(false));
        assertThat(page(base + "/documents?doc=plan")).doesNotContain("Compare versions");
        for (String id : List.of("plan", "design", "state")) {
            mvc.perform(signedInGet(base + "/documents/" + id + "/compare", port.get(), cookie)).andExpect(status().isNotFound());
        }
    }

    @Test
    void onlyTheListsOwnIdsOpenADocument() throws Exception {
        env.ingest();
        for (String id : List.of("nothing", "plan", "..%2fdesign", "..%5c..%5cpom.xml", "design%2fdesign.md", "%2e%2e", "input-x",
                "contract", "state", "order-status.json")) {
            int got = mvc.perform(signedInGet("/", port.get(), cookie).with(r -> {
                URI u = URI.create(base + "/documents/" + id);
                r.setRequestURI(u.getRawPath());
                r.setPathInfo(u.getPath());
                return r;
            })).andReturn().getResponse().getStatus();
            assertThat(got).as(id).isIn(400, 404);
        }
    }
}
