package aisdlc.ui.web.pr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import aisdlc.ui.PageCollector;
import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import aisdlc.engine.HumanActions;
import aisdlc.engine.TestEnv;
import aisdlc.ui.UiApplication;
import aisdlc.ui.web.questions.ScreenEnv;
import aisdlc.vcs.PrService;
import aisdlc.vcs.Restack;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The PR panel (DD-18; 9.7; WP35) over a temp repo with fixture PRs. {@code record}, {@code retargeted} and {@code merged}
 * run the real {@code HumanActions} and are read back from the state; {@code restack} and {@code status} use a spy on
 * {@link PrActions}, so no git remote is needed.
 */
@WebMvcTest(controllers = PrController.class)
@ContextConfiguration(classes = UiApplication.class)
@Import({ScreenEnv.class, PrActions.class})
class PrControllerTest {

    /** The preview, and the markup contract of the PR panel (UI redesign, step 0). */
    @RegisterExtension
    static final PageCollector PAGES = new PageCollector("pr");

    private static final String FEATURE = TestEnv.FEATURE;

    @Autowired
    MockMvc mvc;
    @Autowired
    ScreenEnv.Holder h;
    @MockitoSpyBean
    PrActions actions;

    @BeforeEach
    void setUp() throws Exception {
        h.fresh();
        h.env.engine.store().update(FEATURE, PanelFixture::fill);
        TextFiles.write(h.env.engine.paths().prFile(FEATURE, "p1"),
                "Phase 1: the lookup " + PanelFixture.HOSTILE + "\n\nDescription </pre><script>alert(1)</script>\n- one\n");
        java.nio.file.Files.deleteIfExists(h.env.engine.paths().prFile(FEATURE, "p2"));
    }

    private FeatureState state() {
        return h.env.state();
    }

    private FeatureState.Pr pr(String branch) {
        return state().prs.stream().filter(p -> branch.equals(p.branch)).findFirst().orElseThrow();
    }

    private String page() throws Exception {
        return PAGES.keep(h.base() + "/pr", mvc.perform(get(h.base() + "/pr")).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString());
    }

    // ---- the page ----

    @Test
    void thePageShowsEachPrAndThePreparedOnesLinkTitleAndDescriptionWithCopyButtons() throws Exception {
        String html = page();
        assertThat(html).contains("#11", "merged", "minor", "#12", "open", PanelFixture.PLAN, "main");
        // the prepared PR with a link: Open in ADO, safe target and rel
        assertThat(html).contains("href=\"" + PanelFixture.LINK.replace("&", "&amp;") + "\"", "target=\"_blank\"",
                "rel=\"noopener noreferrer\"", ">Open in ADO<");
        // copy buttons point at the title and the description
        assertThat(html).contains("data-copy=\"#pr-title-1\"", "id=\"pr-title-1\"", "data-copy=\"#pr-description-1\"",
                "id=\"pr-description-1\"");
        // the merged PR has nothing to open
        assertThat(html).containsOnlyOnce(">Open in ADO<");
    }

    @Test
    void aPrWithoutALinkNamesBothBranchesAndShowsTheFourSteps() throws Exception {
        String html = page();
        String p2 = html.substring(html.indexOf("id=\"pr-2\""));
        assertThat(p2).contains("No pull request link could be built for this remote", "source branch " + PanelFixture.P2,
                "target branch " + PanelFixture.P1);
        assertThat(p2).doesNotContain(">Open in ADO<");
        assertThat(p2).contains("The PR file is not there");
        assertThat(p2).contains("Paste the title and the description", "Create the pull request", "Record its number here.");
        // the number form of an unrecorded PR
        assertThat(p2).contains("action=\"" + h.base() + "/pr/record\"", "name=\"branch\" value=\"" + PanelFixture.P2 + "\"");
    }

    @Test
    void aPrWithAnOddLinkIsShownWithoutIt() throws Exception {
        h.env.engine.store().update(FEATURE, s -> s.prs.get(1).link = "javascript:alert(1)");
        String html = page();
        assertThat(html).doesNotContain("javascript:").doesNotContain(">Open in ADO<");
        assertThat(html).contains("No pull request link could be built");
    }

    @Test
    void textFromThePrFileAndTheStateComesOutEscaped() throws Exception {
        h.env.engine.store().update(FEATURE, s -> s.prs.get(2).branch = "aisdlc/x/" + PanelFixture.HOSTILE.replace(" ", "-"));
        String html = page();
        assertThat(html).contains("Phase 1: the lookup &lt;img src=x onerror=alert(1)&gt;");
        assertThat(html).contains("Description &lt;/pre&gt;&lt;script&gt;alert(1)&lt;/script&gt;");
        assertThat(html).doesNotContain("<img src=x").doesNotContain("<script>alert").doesNotContain("</pre><script>");
    }

    @Test
    void theFormsAreThereForRecordRetargetMergedAndRestack() throws Exception {
        String html = page();
        assertThat(html).contains("action=\"" + h.base() + "/pr/retargeted\"", "action=\"" + h.base() + "/pr/merged\"",
                "action=\"" + h.base() + "/pr/restack\"", "action=\"" + h.base() + "/pr/status\"", "Restack onto main",
                "Check merges", "The retarget is done");
        assertThat(html).contains("<option value=\"as-is\">", "<option value=\"minor\">", "<option value=\"major\">",
                "<option value=\"abandoned\">");
        assertThat(html).contains("Retarget PR 12", "web page of the pull request");
    }

    @Test
    void anUnknownRepoOrFeatureIs404() throws Exception {
        mvc.perform(get("/r/000000000000/f/" + FEATURE + "/pr")).andExpect(status().isNotFound());
        mvc.perform(get("/r/" + h.repoId + "/f/not-started/pr")).andExpect(status().isNotFound());
        mvc.perform(post("/r/" + h.repoId + "/f/not-started/pr/status")).andExpect(status().isNotFound());
    }

    // ---- record ----

    @Test
    void recordStoresTheNumberOnThePrOfTheBranch() throws Exception {
        mvc.perform(post(h.base() + "/pr/record").param("branch", PanelFixture.P2).param("number", "13")
                        .param("confirm", "yes"))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl(h.base() + "/pr?result=recorded"));
        FeatureState.Pr p2 = pr(PanelFixture.P2);
        assertThat(p2.number).isEqualTo(13);
        assertThat(p2.recordedAt).isNotNull();
        assertThat(pr(PanelFixture.P1).number).isEqualTo(12);
        assertThat(mvc.perform(get(h.base() + "/pr?result=recorded")).andReturn().getResponse().getContentAsString())
                .contains("The PR number is recorded.");
    }

    @Test
    void recordAsksFirstWithoutConfirm() throws Exception {
        String html = mvc.perform(post(h.base() + "/pr/record").param("branch", PanelFixture.P2).param("number", "13"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("Record 13 as the number of the PR of " + PanelFixture.P2, "name=\"confirm\" value=\"yes\"",
                "name=\"branch\" value=\"" + PanelFixture.P2 + "\"", "name=\"number\" value=\"13\"");
        assertThat(pr(PanelFixture.P2).number).isNull();
    }

    @Test
    void recordRefusesABadNumberAnUnknownBranchAndWhatTheJarRefuses() throws Exception {
        for (String number : new String[] {"", "0", "-3", "twelve", "1.5", "99999999999"}) {
            mvc.perform(post(h.base() + "/pr/record").param("branch", PanelFixture.P2).param("number", number)
                    .param("confirm", "yes")).andExpect(status().is(422));
        }
        String html = mvc.perform(post(h.base() + "/pr/record").param("branch", "aisdlc/other/p9").param("number", "5")
                .param("confirm", "yes")).andExpect(status().is(422)).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("id=\"refusal\"", "No pull request is prepared for that branch.");
        mvc.perform(post(h.base() + "/pr/record").param("number", "5").param("confirm", "yes")).andExpect(status().is(422));
        assertThat(pr(PanelFixture.P2).number).isNull();
        // the jar's own refusal: P1 already has number 12, and 13 is another PR's number
        html = mvc.perform(post(h.base() + "/pr/retargeted").param("branch", PanelFixture.P1).param("number", "13")
                .param("confirm", "yes")).andExpect(status().is(422)).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("is not the PR recorded for " + PanelFixture.P1);
    }

    // ---- retargeted ----

    @Test
    void retargetedMarksThePreparedRetargetDoneAndMovesTheTarget() throws Exception {
        mvc.perform(post(h.base() + "/pr/retargeted").param("branch", PanelFixture.P1).param("number", "12")
                        .param("confirm", "yes"))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl(h.base() + "/pr?result=retargeted"));
        FeatureState.Pr p1 = pr(PanelFixture.P1);
        assertThat(p1.retargets.get(0).recordedAt).isNotNull();
        assertThat(p1.target).isEqualTo("main");
        String html = page();
        assertThat(html).doesNotContain("A retarget is prepared").doesNotContain("A merge below makes a restack due");
    }

    @Test
    void retargetedWithNoPreparedRetargetIsRefused() throws Exception {
        String html = mvc.perform(post(h.base() + "/pr/retargeted").param("branch", PanelFixture.P2).param("number", "13")
                        .param("confirm", "yes"))
                .andExpect(status().is(422)).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("no retarget is prepared");
    }

    // ---- merged ----

    @Test
    void mergedRecordsTheMergeWithItsOutcome() throws Exception {
        mvc.perform(post(h.base() + "/pr/merged").param("number", "12").param("outcome", "major").param("confirm", "yes"))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl(h.base() + "/pr?result=merged"));
        FeatureState.Pr p1 = pr(PanelFixture.P1);
        assertThat(p1.merged).isNotNull();
        assertThat(p1.merged.by).isEqualTo("developer");
        assertThat(p1.outcome).isEqualTo("major");
        assertThat(state().history).extracting(e -> e.event).contains("pr-merged");
    }

    @Test
    void mergedWithAbandonedRecordsTheVerdictOnly() throws Exception {
        mvc.perform(post(h.base() + "/pr/merged").param("number", "12").param("outcome", "abandoned").param("confirm", "yes"))
                .andExpect(status().is3xxRedirection());
        FeatureState.Pr p1 = pr(PanelFixture.P1);
        assertThat(p1.merged).isNull();
        assertThat(p1.outcome).isEqualTo("abandoned");
        assertThat(page()).contains("abandoned");
    }

    @Test
    void mergedAsksFirstAndRefusesABadOutcomeAndAnUnknownNumber() throws Exception {
        String html = mvc.perform(post(h.base() + "/pr/merged").param("number", "12").param("outcome", "minor"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("Record that PR 12 was merged, with the outcome minor", "name=\"outcome\" value=\"minor\"");
        assertThat(pr(PanelFixture.P1).merged).isNull();

        mvc.perform(post(h.base() + "/pr/merged").param("number", "12").param("outcome", "perfect").param("confirm", "yes"))
                .andExpect(status().is(422));
        html = mvc.perform(post(h.base() + "/pr/merged").param("number", "77").param("outcome", "as-is")
                .param("confirm", "yes")).andExpect(status().is(422)).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("no pull request with number 77");
        assertThat(pr(PanelFixture.P1).merged).isNull();
    }

    // ---- restack ----

    private HumanActions fakeHuman(Restack.Result result) {
        HumanActions human = mock(HumanActions.class);
        org.mockito.Mockito.when(human.restack(anyString(), anyString())).thenReturn(result);
        doReturn(human).when(actions).human(any());
        return human;
    }

    @Test
    void restackOntoTheDueTargetCallsTheJarAndShowsWhatItDid() throws Exception {
        Restack.Result result = new Restack.Result(
                List.of(new Restack.Moved("P1", PanelFixture.P1, "main", "old", "new", true)),
                List.of(new PrService.RetargetNote(PanelFixture.P1, 12, PanelFixture.PLAN, "main",
                        "Retarget PR 12 (" + PanelFixture.P1 + ") from plan to main in the web page of the pull request.")),
                List.of("P2 followed P1"), PanelFixture.P1);
        HumanActions human = fakeHuman(result);

        String html = mvc.perform(post(h.base() + "/pr/restack").param("onto", "main").param("confirm", "yes"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        verify(human).restack(FEATURE, "main");
        assertThat(html).contains("id=\"restack-report\"", "P1 (" + PanelFixture.P1 + ") onto main, pushed",
                "Retarget these in ADO", "P2 followed P1");
    }

    @Test
    void restackAsksFirstAndOnlyOntoATargetAMergeMadeDue() throws Exception {
        HumanActions human = fakeHuman(new Restack.Result(List.of(), List.of(), List.of(), "x"));
        String html = mvc.perform(post(h.base() + "/pr/restack").param("onto", "main")).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString();
        assertThat(html).contains("Restack onto main", "name=\"onto\" value=\"main\"", "name=\"confirm\" value=\"yes\"");
        mvc.perform(post(h.base() + "/pr/restack").param("onto", "develop").param("confirm", "yes")).andExpect(status().is(422));
        mvc.perform(post(h.base() + "/pr/restack").param("confirm", "yes")).andExpect(status().is(422));
        verify(human, never()).restack(anyString(), anyString());
    }

    @Test
    void aRestackThatTheJarRefusesIsShownAsOneLine() throws Exception {
        HumanActions human = fakeHuman(null);
        doThrow(AisdlcException.refused("restack needs a clean working tree; commit or stash first.\nChanged: a.txt"))
                .when(human).restack(FEATURE, "main");
        String html = mvc.perform(post(h.base() + "/pr/restack").param("onto", "main").param("confirm", "yes"))
                .andExpect(status().is(422)).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("restack needs a clean working tree; commit or stash first. Changed: a.txt");
    }

    // ---- check merges ----

    @Test
    void checkMergesShowsWhatPrServiceStatusFound() throws Exception {
        PrService.StatusReport report = new PrService.StatusReport(
                List.of(new PrService.Row("phase", "P1", PanelFixture.P1, 12, "main", "merged", "abcdef0123456789", "as-is", null,
                        false)),
                List.of("PR for " + PanelFixture.P2 + " is prepared but its number is not recorded"));
        doReturn(report).when(actions).status(any(), anyString());

        String html = mvc.perform(post(h.base() + "/pr/status")).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();

        assertThat(html).contains("id=\"status-report\"", "#12 (P1)", "merged", "abcdef0123456789", "is prepared but its "
                + "number is not recorded");
    }

    @Test
    void checkMergesIsRefusedWithOneLineWhenTheJarRefuses() throws Exception {
        doThrow(AisdlcException.usage("git is not available")).when(actions).status(any(), anyString());
        String html = mvc.perform(post(h.base() + "/pr/status")).andExpect(status().is(422)).andReturn().getResponse()
                .getContentAsString();
        assertThat(html).contains("git is not available");
    }
}
