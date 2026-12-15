package aisdlc.ui.web.audit;

import static aisdlc.ui.TestUi.signedInGet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import aisdlc.engine.TestEnv;
import aisdlc.questions.Answer;
import aisdlc.runner.ApprovalLog;
import aisdlc.ui.PageCollector;
import aisdlc.ui.TestUi;
import aisdlc.ui.UiApplication;
import aisdlc.ui.security.ServerPort;
import aisdlc.ui.security.SessionCookies;
import aisdlc.ui.web.features.WebFixture;
import java.nio.file.Path;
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
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The Audit trail tab over a feature's real records (UI redesign, step 6): the history, the answers, and the agents'
 * requests (step 5), filtered without JavaScript, and exported as a file. Stored text comes out escaped.
 */
@SpringBootTest(classes = {UiApplication.class, WebFixture.Config.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AuditControllerTest {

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
        env.ingest();
        env.setStage(4);
        env.questions().add(List.of(TestEnv.q("Which name?", "developer", false, "low"),
                TestEnv.q("Which code?", "ba", false, "low")));
        env.questions().answer("GQ-001", "order number", null, Answer.UI);
        env.questions().answerFor("GQ-002", "404", "Priya " + EVIL, null);
        env.engine.store().update(F, s -> s.record(env.clock, "knowledge.waived", new java.util.LinkedHashMap<>(
                Map.of("id", "resilience.timeouts", "reason", "no back end " + EVIL))));
        ApprovalLog log = new ApprovalLog(env.engine.paths());
        log.record(F, new ApprovalLog.Line(env.clock.iso(), env.clock.iso(), "r1", 4, "S-1", null, "aisdlc:griller", "shell",
                "aisdlc questions add " + EVIL, "Write the questions", "ALLOWED_ONCE", null));
    }

    @AfterEach
    void tearDown() {
        WebFixture.listRepos(fixture.home);
    }

    private MockHttpServletResponse get(String path) throws Exception {
        return mvc.perform(signedInGet(path, port.get(), cookie)).andExpect(status().isOk()).andReturn().getResponse();
    }

    private String page(String path) throws Exception {
        return PAGES.keep(path, get(path).getContentAsString());
    }

    @Test
    void thePageListsWhatHappenedWithWhoDidItAndTheProof() throws Exception {
        String html = page(base + "/audit");
        assertThat(html).contains("aria-current=\"page\">Audit trail</a>", "Started the feature: full workflow.",
                "Added the design document.", "Answered GQ-001.", "Answered GQ-002.", "Priya " + EVIL_OUT,
                "Allowed the griller agent to run a command, once.", "The agent&#39;s reason: Write the questions",
                "Waived resilience.timeouts for the whole feature.", ">Waiver<",
                "Approvals given in a terminal are not listed", "id=\"latest\"").doesNotContain(EVIL);
        assertThat(html).as("no stage list beside it").doesNotContain("class=\"stage-nav\"");
        // the history's own event and the answers' file tell one story: each answer once
        assertThat(html.split("Answered GQ-001\\.", -1)).hasSize(2);
    }

    @Test
    void theFiltersAreInTheAddressSoTheyWorkWithoutJavaScript() throws Exception {
        String html = page(base + "/audit?show=approval");
        assertThat(html).contains("Allowed the griller agent", "name=\"show\" value=\"approval\"")
                .doesNotContain("Added the design document.");
        assertThat(page(base + "/audit?who=you&stage=1")).contains("Added the design document.", "<option value=\"1\" selected")
                .doesNotContain("Answered GQ-001.");
        assertThat(page(base + "/audit?who=agent&stage=1")).contains("Nothing matches these filters.");
    }

    @Test
    void theExportIsAFileWithTheSameListAndEscapedText() throws Exception {
        MockHttpServletResponse r = get(base + "/audit/export?show=decision");
        assertThat(r.getHeader("Content-Disposition")).isEqualTo("attachment; filename=\"audit-trail-" + F + ".md\"");
        assertThat(r.getContentType()).startsWith("text/markdown");
        String md = r.getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(md).contains("# Audit trail of order-status", "Waived resilience.timeouts", EVIL_OUT, "only: decisions and overrides")
                .doesNotContain(EVIL).doesNotContain("Added the design document.");
    }

    @Test
    void theStageRecordCountsTheRequestsAndLeadsHere() throws Exception {
        assertThat(page(base + "/stages/4")).contains("Requests of the agents", "You allowed 1",
                "href=\"" + base + "/audit?show=approval&amp;stage=4\"");
    }

    @Test
    void aFeatureWithDamagedRecordsStillShowsItsTrail() throws Exception {
        java.nio.file.Files.writeString(new ApprovalLog(env.engine.paths()).file(F), "{ broken\n",
                java.nio.file.StandardOpenOption.APPEND);
        java.nio.file.Files.writeString(env.featureDir().resolve("questions.json"), "not json");
        assertThat(page(base + "/audit")).contains("Added the design document.", "Allowed the griller agent");
    }
}
