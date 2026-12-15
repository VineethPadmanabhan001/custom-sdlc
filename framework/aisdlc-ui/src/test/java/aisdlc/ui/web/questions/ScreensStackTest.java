package aisdlc.ui.web.questions;

import static aisdlc.ui.TestUi.fromPage;
import static aisdlc.ui.TestUi.signedIn;
import static aisdlc.ui.TestUi.signedInGet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import aisdlc.core.Json;
import aisdlc.engine.TestEnv;
import aisdlc.questions.Question;
import aisdlc.questions.QuestionService;
import aisdlc.ui.RepoRegistry;
import aisdlc.ui.TestUi;
import aisdlc.ui.UiApplication;
import aisdlc.ui.security.ServerPort;
import aisdlc.ui.security.SessionCookies;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The four screens of WP35 in the whole application (the real filters, the real runner of the repo, the shell's layout):
 * every page renders for a started feature, a change needs the Origin header, and a refusal is status 422. Their logic is
 * tested in each screen's own slice test.
 */
@SpringBootTest(classes = {UiApplication.class, TestUi.Config.class}, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ScreensStackTest {

    private static Path tmp;
    private static TestEnv env;

    @Autowired
    MockMvc mvc;
    @Autowired
    ServerPort serverPort;
    @Autowired
    SessionCookies cookies;
    @Autowired
    TestUi.Fixture fixture;

    private String cookie;
    private String base;

    @BeforeEach
    void setUp() throws Exception {
        if (env == null) {
            tmp = Files.createTempDirectory("aisdlc-ui-screens");
            env = new TestEnv(tmp);
            env.start();
        }
        Json.write(fixture.home.reposJson(), Map.of("repos", List.of(Map.of("path", env.root.toString()))));
        cookie = cookies.issue();
        base = "/r/" + RepoRegistry.idOf(env.root) + "/f/" + TestEnv.FEATURE;
    }

    @AfterAll
    static void tearDown() {
        TestUi.deleteTree(tmp);
    }

    private int port() {
        return serverPort.get();
    }

    @Test
    void everyPageRendersInTheLayoutForAStartedFeature() throws Exception {
        for (String screen : List.of("/questions", "/progress", "/pr")) {
            String html = mvc.perform(signedInGet(base + screen, port(), cookie)).andExpect(status().isOk()).andReturn()
                    .getResponse().getContentAsString();
            assertThat(html).contains("<span class=\"feature\">" + TestEnv.FEATURE + "</span>",
                    "<nav class=\"tabs\" aria-label=\"Feature views\">", "href=\"" + base + "/pr\"");
            if (!screen.equals("/pr")) {
                // a page of the workflow has the stage list, which links each stage's screen (the PR panel is a view of
                // its own, without the list)
                assertThat(html).contains("href=\"" + base + "/questions\"");
            }
        }
    }

    /**
     * The shell of a started feature (UI redesign, step 2): the stage list with the display names in their groups, the
     * current stage marked, each stage linked to the screen that shows its work; the PR panel is its own view, without
     * the list; and the idle feature counts in "Needs you", linked to it.
     */
    @Test
    void aStartedFeatureHasItsStageListAndCountsInNeedsYou() throws Exception {
        String questions = mvc.perform(signedInGet(base + "/questions", port(), cookie)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(questions).contains("<nav class=\"stage-nav\" aria-label=\"Workflow stages\">",
                ">Understand<", ">Plan<", ">Build, once per phase<", ">Close<",
                ">1 Gather inputs<", ">4 Questions<", ">5 Clarifications record<", ">12 Retro<",
                "href=\"" + base + "/inputs\"", "href=\"" + base + "/review/clarifications\"",
                "href=\"" + base + "/live\">Agent activity</a>");
        // the feature is at stage 0, the start of stage 1: stage 1 is the current one in the list
        assertThat(questions).containsPattern("class=\"stage-item current\" href=\"" + base + "/inputs\"\\s+aria-current=\"step\"");
        assertThat(questions).contains("<span class=\"pill brand\">Full workflow</span>");
        assertThat(questions).containsPattern("class=\"needs-you\" href=\"" + base + "/\"><span class=\"dot warn\"></span>"
                + "<span>Needs you: 1</span>");
        String pr = mvc.perform(signedInGet(base + "/pr", port(), cookie)).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString();
        assertThat(pr).doesNotContain("class=\"stage-nav\"")
                .containsPattern("href=\"" + base + "/pr\"\\s+aria-current=\"page\">Pull requests</a>");
    }

    @Test
    void aChangeNeedsTheOriginHeaderAndTheCookie() throws Exception {
        QuestionService questions = env.questions();
        String id = questions.add(List.of(TestEnv.q("Which name?", "developer", false, "medium"))).get(0).id;

        mvc.perform(signedIn(post(base + "/questions/" + id + "/answer"), port(), cookie).param("text", "x"))
                .andExpect(status().isForbidden());
        mvc.perform(post(base + "/questions/" + id + "/answer").header("Host", "127.0.0.1:" + port())
                .header("Origin", "http://127.0.0.1:" + port()).param("text", "x")).andExpect(status().isUnauthorized());
        assertThat(questions.get(id).orElseThrow().answer).isNull();

        mvc.perform(fromPage(post(base + "/questions/" + id + "/answer"), port(), cookie).param("text", "typed answer"))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", base + "/questions?result=answered"));
        Question q = questions.get(id).orElseThrow();
        assertThat(q.answer.text).isEqualTo("typed answer");
        assertThat(q.answer.source).isEqualTo("developer, in the UI");
    }

    @Test
    void aDecisionWithNoOpenDecisionIsRefusedByTheRealRunner() throws Exception {
        mvc.perform(fromPage(post(base + "/decisions/S-NONE"), port(), cookie).param("choice", "accept"))
                .andExpect(status().is(422));
        mvc.perform(get(base + "/questions").header("Host", "127.0.0.1:" + port())).andExpect(status().isUnauthorized());
    }
}
