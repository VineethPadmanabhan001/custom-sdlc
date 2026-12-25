package aisdlc.ui.web.features;

import static aisdlc.ui.TestUi.signedInGet;
import static aisdlc.ui.TestUi.signedInPost;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import aisdlc.ui.PageCollector;
import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import aisdlc.engine.StartService;
import aisdlc.engine.TestEnv;
import aisdlc.ui.TestUi;
import aisdlc.ui.UiApplication;
import aisdlc.ui.WaitingApprovals;
import aisdlc.ui.security.ServerPort;
import aisdlc.ui.security.SessionCookies;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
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
 * The features list (9.3; WP34's proof): two fixture repos with their features (mode, stage, open run, waiting
 * approvals, last change); <b>Start</b> runs {@code StartService} with the stable jar of {@code install.json}, in full
 * and quick mode; <b>Start</b> is refused without {@code install.json}; refusals show the list with status 422.
 */
@SpringBootTest(classes = {UiApplication.class, WebFixture.Config.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class FeaturesListTest {

    /** The preview, and the markup contract of the features list (UI redesign, step 0). */
    @RegisterExtension
    static final PageCollector PAGES = new PageCollector("home");

    @Autowired
    MockMvc mvc;
    @Autowired
    ServerPort port;
    @Autowired
    SessionCookies cookies;
    @Autowired
    TestUi.Fixture fixture;
    @Autowired
    WaitingApprovals approvals;

    @TempDir
    Path tmp;

    private String cookie;
    private TestEnv a;
    private TestEnv b;
    private Path jar;

    @BeforeEach
    void setUp() throws Exception {
        cookie = cookies.issue();
        jar = WebFixture.install(fixture.home);
        a = new TestEnv(Files.createDirectories(tmp.resolve("a")), true);
        b = new TestEnv(Files.createDirectories(tmp.resolve("b")), true);
        Files.createDirectories(a.root.resolve(".aisdlc"));
        Files.createDirectories(b.root.resolve(".aisdlc"));
        WebFixture.listRepos(fixture.home, a.root, b.root);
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
    void theListShowsBothReposWithTheirFeatures() throws Exception {
        a.start("full");
        a.setStage(4);
        a.engine.store().update(TestEnv.FEATURE, s -> {
            FeatureState.Run run = new FeatureState.Run();
            run.id = "run-1";
            run.startedAt = "2026-12-13T10:00:00Z";
            run.leaseUntil = "2999-01-01T00:00:00Z";
            run.frontEnd = "cli";
            s.run = run;
        });
        new StartService(b.engine).start("other-thing", "understand");
        String repoA = WebFixture.id(a.root);
        String repoB = WebFixture.id(b.root);
        CompletableFuture<String> waiting = new CompletableFuture<>();
        approvals.add("req-list", repoA, TestEnv.FEATURE, waiting, "USER_NOT_AVAILABLE");
        try {
            String html = page("/");
            assertThat(html).contains(escape(a.root.toString()), escape(b.root.toString()));
            assertThat(html).contains("data-repo-id=\"" + repoA + "\"", "data-repo-id=\"" + repoB + "\"");
            // feature of repo A: full mode, stage 4 grill, the CLI's open run with its lease, one approval waiting
            String rowA = row(html, TestEnv.FEATURE);
            assertThat(rowA).contains(">Full workflow<", "Stage 4 of 12: Questions", "Approve a request", "Started ",
                    "Started the feature: full workflow", "href=\"/r/" + repoA + "/f/" + TestEnv.FEATURE + "/\"");
            assertThat(rowA.split("class=\"done\"", -1)).as("three stages done in its bar").hasSize(4);
            // feature of repo B: understand mode, stage 0, no run
            String rowB = row(html, "other-thing");
            assertThat(rowB).contains(">Understand only<", "Stage 1 of 5: Gather inputs", "Start the feature",
                    "href=\"/r/" + repoB + "/f/other-thing/\"");
            // repo paths are shown, never put in a URL
            assertThat(html).doesNotContainPattern("(href|action)=\"[^\"]*" + java.util.regex.Pattern.quote(
                    tmp.getFileName().toString()) + "[^\"]*\"");
            // each repo has its start form, posting to its ID
            assertThat(html).contains("action=\"/r/" + repoA + "/features\"", "action=\"/r/" + repoB + "/features\"");
        } finally {
            waiting.complete("ALLOW_ONCE");
        }
    }

    /** Slice 2, DD-30 (WP66): a linked feature shows its link as one line of text; a feature with no link shows none. */
    @Test
    void aLinkedFeatureShowsItsLinkLine() throws Exception {
        a.start("full");
        new StartService(b.engine).start("util-x", "full", null, null, a.root + "#" + TestEnv.FEATURE);
        String html = page("/");
        assertThat(row(html, "util-x")).contains("<div class=\"muted link-line\">linked to order-status in "
                + escape(a.root.toString()) + "</div>");
        assertThat(row(html, TestEnv.FEATURE)).doesNotContain("linked to");
    }

    /** D-089: the scratch files of a repo, listed on the features list, and removed with Clean up; the record stays. */
    @Test
    void cleanUpRemovesTheScratchFilesAndKeepsTheRecord() throws Exception {
        a.start("full");
        Path logs = a.root.resolve(".aisdlc/local/logs/" + TestEnv.FEATURE);
        Path old = logs.resolve("PC-0001.log");
        aisdlc.core.TextFiles.write(old, "old build output\n");
        Files.setLastModifiedTime(old, java.nio.file.attribute.FileTime.fromMillis(1_000_000L));
        aisdlc.core.TextFiles.write(logs.resolve("PC-0002.log"), "newest build output\n");
        String repoA = WebFixture.id(a.root);
        String html = page("/");
        assertThat(html).contains("id=\"cleanup-" + repoA + "\"", "Scratch files on this machine", "1 build log (",
                "action=\"/r/" + repoA + "/cleanup\"");
        assertThat(html).doesNotContain("id=\"cleanup-" + WebFixture.id(b.root) + "\"");

        String done = mvc.perform(signedInPost("/r/" + repoA + "/cleanup", port.get(), cookie)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(done).contains("Removed 1 scratch file").doesNotContain("id=\"cleanup-" + repoA + "\"");
        assertThat(old).doesNotExist();
        assertThat(logs.resolve("PC-0002.log")).as("the newest log of a feature in progress").exists();
        assertThat(a.state().history).anyMatch(h -> aisdlc.engine.Cleanup.EVENT.equals(h.event));
    }

    @Test
    void startRunsStartServiceWithTheStableJar() throws Exception {
        String repoA = WebFixture.id(a.root);
        mvc.perform(signedInPost("/r/" + repoA + "/features", port.get(), cookie).param("name", "order-status")
                        .param("mode", "full"))
                .andExpect(status().is3xxRedirection()).andExpect(header().string("Location", "/r/" + repoA + "/f/order-status/?result=created"));
        FeatureState s = a.engine.store().read("order-status");
        assertThat(s.mode).isEqualTo("full");
        assertThat(s.stage).isZero();
        // the guards installed by start run the stable jar of install.json (O-75), not the UI jar
        String hooks = TextFiles.read(a.root.resolve(".github/copilot/settings.local.json"));
        assertThat(hooks).contains(jar.toAbsolutePath().toString().replace("\\", "\\\\"));
        assertThat(page("/r/" + repoA + "/f/order-status/?result=created"))
                .contains("The feature was started. Its first stage is below.");
    }

    @Test
    void startInQuickModeTakesTheDescriptionAndTheApiAnswer() throws Exception {
        String repoA = WebFixture.id(a.root);
        mvc.perform(signedInPost("/r/" + repoA + "/features", port.get(), cookie).param("name", "quick-fix")
                        .param("mode", "quick").param("description", "Return 404 for an unknown order")
                        .param("apiChange", "no"))
                .andExpect(status().is3xxRedirection());
        FeatureState s = a.engine.store().read("quick-fix");
        assertThat(s.mode).isEqualTo("quick");
        assertThat(s.quick.description).isEqualTo("Return 404 for an unknown order");
        assertThat(s.quick.apiChange).isFalse();
        assertThat(s.skipped).extracting(k -> k.stage).containsExactly(1, 2, 3, 4, 5, 7);
        assertThat(a.engine.paths().quickDescription("quick-fix")).exists();
    }

    @Test
    void quickModeWithoutTheDescriptionOrTheApiAnswerIsRefused() throws Exception {
        String repoA = WebFixture.id(a.root);
        String html = mvc.perform(signedInPost("/r/" + repoA + "/features", port.get(), cookie)
                        .param("name", "quick-fix").param("mode", "quick").param("apiChange", "no"))
                .andExpect(status().is(422)).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("quick mode needs a one-line description");
        html = mvc.perform(signedInPost("/r/" + repoA + "/features", port.get(), cookie)
                        .param("name", "quick-fix").param("mode", "quick").param("description", "x"))
                .andExpect(status().is(422)).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("with yes or no");
        assertThat(a.engine.store().exists("quick-fix")).isFalse();
        assertThat(a.engine.paths().featureDir("quick-fix")).doesNotExist();
    }

    @Test
    void startIsRefusedWithoutInstallJson() throws Exception {
        WebFixture.uninstall(fixture.home);
        String repoA = WebFixture.id(a.root);
        String html = mvc.perform(signedInPost("/r/" + repoA + "/features", port.get(), cookie)
                        .param("name", "order-status").param("mode", "full"))
                .andExpect(status().is(422)).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("run `aisdlc setup`");
        assertThat(a.engine.store().exists("order-status")).isFalse();
        assertThat(page("/")).contains("aisdlc is not set up on this machine", "data-copy=\"#setup-command\"")
                .as("no form that cannot work").doesNotContain("class=\"start-form\"");
    }

    /** Mock-ups 13 and 27: the first run, and the quick change's two fields, which a refused form keeps. */
    @Test
    void theFirstRunSaysWhatAFeatureIsAndARefusedQuickChangeKeepsItsFields() throws Exception {
        assertThat(page("/")).contains("No feature has been started yet", "Start your first feature",
                "href=\"/how-it-works\"", "All 12 stages").doesNotContain("class=\"plain features-table\"");
        String repoA = WebFixture.id(a.root);
        String html = PAGES.keep("/", mvc.perform(signedInPost("/r/" + repoA + "/features", port.get(), cookie)
                        .param("name", "quick-fix").param("mode", "quick").param("description", "Return 404 <b>"))
                .andExpect(status().is(422)).andReturn().getResponse().getContentAsString());
        assertThat(html).contains("value=\"quick-fix\"", "value=\"Return 404 &lt;b&gt;\"")
                .containsPattern("value=\"quick\" class=\"quick\"[^>]*checked");
    }

    @Test
    void theHelpPageSaysWhatTheDeveloperDoesAtEachStage() throws Exception {
        String html = page("/how-it-works");
        assertThat(html).contains("How a feature moves, stage by stage", "1 Gather inputs", "12 Retro", "8 Build, for each phase");
        assertThat(html.split(">You act<", -1)).as("the sentence above the table counts them").hasSize(7);
        assertThat(html.split(">You review<", -1)).hasSize(5);
        assertThat(html.split(">Automatic<", -1)).hasSize(3);
        assertThat(html).contains("you act in 6, review in 4, and 2 run by themselves");
    }

    @Test
    void aBadNameOrModeIsRefusedAndShownEscaped() throws Exception {
        String repoA = WebFixture.id(a.root);
        String html = mvc.perform(signedInPost("/r/" + repoA + "/features", port.get(), cookie)
                        .param("name", "<b>Bad</b>").param("mode", "full"))
                .andExpect(status().is(422)).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("class=\"result refusal\"").doesNotContain("<b>Bad</b>");
        html = mvc.perform(signedInPost("/r/" + repoA + "/features", port.get(), cookie)
                        .param("name", "order-status").param("mode", "sideways"))
                .andExpect(status().is(422)).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("mode must be full, understand or quick");
        // an unknown repo ID is a 404
        mvc.perform(signedInPost("/r/000000000000/features", port.get(), cookie).param("name", "x1"))
                .andExpect(status().isNotFound());
    }

    private static String row(String html, String feature) {
        int at = html.indexOf("data-feature=\"" + feature + "\"");
        assertThat(at).as("the row of " + feature).isPositive();
        return html.substring(at, html.indexOf("</tr>", at));
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;");
    }
}
