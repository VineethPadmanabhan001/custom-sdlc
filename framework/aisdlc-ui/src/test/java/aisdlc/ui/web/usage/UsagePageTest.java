package aisdlc.ui.web.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import aisdlc.ui.PageCollector;
import aisdlc.core.Clock;
import aisdlc.core.InstallInfo;
import aisdlc.core.Json;
import aisdlc.core.Locations;
import aisdlc.core.TextFiles;
import aisdlc.core.UserHome;
import aisdlc.engine.TestEnv;
import aisdlc.runner.UsageLine;
import aisdlc.runner.UsageRecorder;
import aisdlc.ui.RepoRegistry;
import aisdlc.ui.TestUi;
import aisdlc.ui.UiApplication;
import aisdlc.ui.UiContext;
import aisdlc.ui.UiEngines;
import aisdlc.ui.UiSettings;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The usage page (slice 1c, section 9.10; WP36): fixture {@code usage.jsonl} lines summed per stage and per feature, the
 * terminal runs from a fake Copilot folder (O-79), escaping, and the 404s. The page writes nothing.
 */
@WebMvcTest(controllers = UsageController.class)
@ContextConfiguration(classes = UiApplication.class)
@Import(UsagePageTest.Beans.class)
class UsagePageTest {

    /** The preview of the Usage screen (UI redesign, step 0); no markup contract of its own. */
    @RegisterExtension
    static final PageCollector PAGES = new PageCollector();

    private static final String FEATURE = TestEnv.FEATURE;

    /** A temp repo with the feature started, a user home that lists it, and a fake Copilot folder. */
    static final class World implements AutoCloseable {
        final Path tmp;
        final TestEnv env;
        final UserHome home;
        final Path copilot;
        final UiContext context;

        World() {
            try {
                tmp = Files.createTempDirectory("aisdlc-wp36-usage");
                env = new TestEnv(tmp);
                env.start();
                home = UserHome.of(tmp.resolve("user-home"));
                Files.createDirectories(home.root());
                Json.write(home.reposJson(), Map.of("repos", List.of(Map.of("path", env.root.toString()))));
                InstallInfo info = new InstallInfo();
                info.jar = env.jar.toString();
                info.write(home.installJson());
                copilot = Files.createDirectories(tmp.resolve("copilot"));
                Locations locations = Locations.of(env.platformHome, null, home.root());
                context = new UiContext(home, locations, Clock.system(), UiSettings.load(locations).requireValid(), 0,
                        null, "test", false, url -> { },
                        new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8), c -> { });
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        String url() {
            return "/r/" + RepoRegistry.idOf(env.root) + "/f/" + FEATURE + "/usage";
        }

        @Override
        public void close() {
            TestUi.deleteTree(tmp);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Beans {

        @Bean(destroyMethod = "close")
        World world() {
            return new World();
        }

        @Bean
        UiContext uiContext(World world) {
            return world.context;
        }

        @Bean
        RepoRegistry repoRegistry(UiContext context) {
            return new RepoRegistry(context);
        }

        @Bean
        UiEngines uiEngines(UiContext context) {
            return new UiEngines(context);
        }

        @Bean
        TerminalUsage terminalUsage(World world) {
            return new TerminalUsage(world.copilot);
        }
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    World w;

    @BeforeEach
    void clean() throws IOException {
        Files.deleteIfExists(w.env.engine.paths().usageFile(FEATURE));
        TestUi.deleteTree(w.copilot);
        Files.createDirectories(w.copilot);
    }

    private String page() throws Exception {
        return PAGES.keep(w.url(), mvc.perform(get(w.url())).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString());
    }

    private static UsageLine line(int stage, String step, String work, String agent, String session, String model,
                                  long in, long out, long cacheRead, long cacheWrite, long reasoning, double cost,
                                  long ms, String outcome) {
        return new UsageLine("2026-12-13T10:00:00Z", FEATURE, stage, step, work, agent, session, model, in, out, cacheRead,
                cacheWrite, reasoning, cost, 2, ms, "ui", outcome);
    }

    private void record(UsageLine... lines) {
        UsageRecorder r = new UsageRecorder(w.env.engine.paths());
        for (UsageLine l : lines) {
            r.record(l);
        }
    }

    /** The text of the cells of the first row of a table section that has this class. */
    private static List<String> cells(String html, String rowClass) {
        Matcher row = Pattern.compile("<tr class=\"" + rowClass + "\"[^>]*>(.*?)</tr>", Pattern.DOTALL).matcher(html);
        assertThat(row.find()).as(rowClass).isTrue();
        Matcher cell = Pattern.compile("<t[hd][^>]*>(.*?)</t[hd]>", Pattern.DOTALL).matcher(row.group(1));
        List<String> out = new java.util.ArrayList<>();
        while (cell.find()) {
            out.add(cell.group(1).replaceAll("<[^>]+>", "").strip());
        }
        return out;
    }

    private static String section(String html, String id) {
        int a = html.indexOf("id=\"" + id + "\"");
        assertThat(a).as(id).isGreaterThanOrEqualTo(0);
        int b = html.indexOf("</section>", a);
        return html.substring(a, b);
    }

    // ---- per stage and per step ----

    @Test
    void theRunsAreSummedPerStageAndPerFeatureInAiCreditsAndTokensOnly() throws Exception {
        record(
                line(4, "S-1", null, "aisdlc:griller", "sess-a", "claude-sonnet-5.5", 1000, 200, 500, 10, 30, 1.0, 65_000, "idle"),
                line(8, "S-2", "P1-T1", "aisdlc:builder", "sess-b", "claude-sonnet-5.5", 2000, 400, 800, 20, 40, 2.5, 120_000, "idle"),
                line(8, "S-3", "P1-T2", "aisdlc:builder", "sess-c", "claude-opus-5", 3000, 600, 1200, 30, 50, 3.25, 3_723_000, "error"),
                line(8, "S-5", "P2-T1", "aisdlc:builder", "sess-e", "claude-sonnet-5.5", 5, 5, 0, 0, 0, 1.0, 1_000, "idle"),
                line(9, "S-4", null, "aisdlc:reviewer", "sess-d", "claude-sonnet-5.5", 100, 20, 0, 0, 0, 0.5, 6_000, "idle"));
        String html = page();

        // every run, with its five token counts, its time and how it ended
        Matcher steps = Pattern.compile("<tr class=\"step\">(.*?)</tr>", Pattern.DOTALL).matcher(html);
        List<String> rows = new java.util.ArrayList<>();
        while (steps.find()) {
            rows.add(steps.group(1).replaceAll("<[^>]+>", "|").replaceAll("\\s+", " ").replaceAll("(\\| ?)+", "|").strip());
        }
        assertThat(rows).hasSize(5);
        assertThat(rows.get(2)).isEqualTo("|Builder run|8 Build, phase 1|claude-opus-5|3,000|600|1,200|30|50|not reported|1 h 2 min|error|");

        // a phase stage has a row for each phase
        assertThat(row(html, "stage-8-P1")).containsExactly("8 Build, phase 1", "Builder, claude-sonnet-5.5; Builder, claude-opus-5",
                "2", "not measured", "1 h 4 min", "5,000", "1,000", "not reported");
        assertThat(row(html, "stage-8-P2")).startsWith("8 Build, phase 2");
        assertThat(row(html, "stage-4")).containsExactly("4 Questions", "Griller, claude-sonnet-5.5", "1", "not measured",
                "1 min 5 s", "1,000", "200", "not reported");
        assertThat(html).contains("href=\"" + w.url().replace("/usage", "/stages/8?phase=P1") + "\"");

        // the feature's sums
        assertThat(html).contains("5 agent runs", "4 on claude-sonnet-5.5, 1 on claude-opus-5", "7,330 tokens", "6,105 in, 1,225 out",
                "AI credits not reported", "by tokens,").doesNotContain("id=\"no-usage\"");
        assertThat(html).as("the user, 2026-12-15: AI credits only").doesNotContainIgnoringCase("premium");
    }

    private static List<String> row(String html, String id) {
        Matcher row = Pattern.compile("<tr class=\"stage-total\" id=\"" + id + "\">(.*?)</tr>", Pattern.DOTALL).matcher(html);
        assertThat(row.find()).as(id).isTrue();
        Matcher cell = Pattern.compile("<td>(.*?)</td>", Pattern.DOTALL).matcher(row.group(1));
        List<String> out = new java.util.ArrayList<>();
        while (cell.find()) {
            out.add(cell.group(1).replaceAll("<[^>]+>", "").strip());
        }
        return out;
    }

    @Test
    void theLargestBriefOfAStageIsShownAndTheOnesOverTheLimitAreCounted() throws Exception {
        // slice 2 (DD-31 rule 4): from step.issued's briefChars and the brief.large warnings
        w.env.engine.store().update(FEATURE, s -> {
            for (Object[] b : new Object[][] {{"S-b1", 1200}, {"S-b2", 70000}}) {
                java.util.Map<String, Object> d = new java.util.LinkedHashMap<>();
                d.put("id", b[0]);
                d.put("kind", "agent");
                d.put("stage", 4);
                d.put("agent", "aisdlc:griller");
                d.put("briefChars", b[1]);
                s.history.add(new aisdlc.core.FeatureState.HistoryEntry("2026-12-13T10:00:00Z", "step.issued", d));
            }
            s.history.add(new aisdlc.core.FeatureState.HistoryEntry("2026-12-13T10:00:00Z", "brief.large",
                    new java.util.LinkedHashMap<>(java.util.Map.of("id", "S-b2", "briefChars", 70000, "maxChars", 60000))));
        });
        record(line(4, "S-b1", null, "aisdlc:griller", "a", "m", 1, 1, 0, 0, 0, 0, 1000, "idle"),
                line(4, "S-b2", null, "aisdlc:griller", "b", "m", 9, 9, 0, 0, 0, 0, 1000, "idle"));
        String html = page();
        assertThat(row(html, "stage-4")).contains("70,000");
        assertThat(html).contains("1 were over the size limit of the team");
        // each run leads to its steps, and says why it ran
        assertThat(html).contains("href=\"" + w.url().replace("/usage", "/runs/S-b1") + "\"", "First read of the inputs",
                "Another round, after the answers");
        w.env.engine.store().update(FEATURE, s -> s.history.removeIf(h -> "step.issued".equals(h.event)
                || "brief.large".equals(h.event)));
    }

    @Test
    void withNoUsageFileThePageSaysSoAndWritesNothing() throws Exception {
        String html = page();
        assertThat(html).contains("id=\"no-usage\"").doesNotContain("feature-total");
        assertThat(w.env.engine.paths().usageFile(FEATURE)).doesNotExist();
        assertThat(html).contains("id=\"no-terminal\"");
    }

    @Test
    void aDamagedLineIsSkippedAndAgentTextIsEscaped() throws Exception {
        record(line(8, "S-1", "P1-T1", "<img src=x onerror=alert(1)>", "sess-a", "</script><script>alert(1)</script>",
                1, 2, 3, 4, 5, 0.0, 1000, "idle"));
        Files.writeString(w.env.engine.paths().usageFile(FEATURE), "this is not json\n", StandardCharsets.UTF_8,
                java.nio.file.StandardOpenOption.APPEND);
        String html = page();
        assertThat(html).contains("&lt;img src=x onerror=alert(1)&gt;")
                .contains("&lt;/script&gt;&lt;script&gt;alert(1)&lt;/script&gt;");
        assertThat(html).doesNotContain("<img").doesNotContain("<script>alert");
        assertThat(html).contains(">1</td>", ">2</td>", ">3</td>", ">4</td>", ">5</td>");
    }

    // ---- terminal runs (O-79) ----

    private void session(String id, Path cwd, String... eventLines) throws IOException {
        Path dir = Files.createDirectories(w.copilot.resolve("session-state").resolve(id));
        TextFiles.write(dir.resolve("workspace.yaml"), "id: " + id + "\ncwd: \"" + cwd.toString().replace('\\', '/') + "\"\n");
        TextFiles.write(dir.resolve("events.jsonl"), String.join("\n", eventLines) + "\n");
    }

    private static String usageEvent(long in, long out, long cacheRead, long cacheWrite, long reasoning) {
        return "{\"type\":\"assistant.usage\",\"data\":{\"model\":\"m\",\"inputTokens\":" + in + ",\"outputTokens\":" + out
                + ",\"cacheReadTokens\":" + cacheRead + ",\"cacheWriteTokens\":" + cacheWrite + ",\"reasoningTokens\":"
                + reasoning + "}}";
    }

    @Test
    void terminalSessionsAreSummedFromTheSessionLogAndTheUisOwnAreLeftOut() throws Exception {
        // a session the UI ran: it is in usage.jsonl, so it would count twice
        record(line(4, "S-1", null, "aisdlc:griller", "ui-session", "m", 10, 10, 0, 0, 0, 0.0, 1000, "idle"));
        session("ui-session", w.env.root, usageEvent(999, 999, 0, 0, 0));
        // terminal sessions of this repo: two usage events each, and one with only a usage record
        session("term-1", w.env.root, usageEvent(100, 10, 50, 5, 1), usageEvent(200, 20, 60, 6, 2),
                "{\"type\":\"assistant.message\",\"data\":{\"content\":\"hello\"}}", "not json");
        session("term-2", w.env.root.resolve("docs"), usageEvent(1000, 100, 0, 0, 0));
        session("term-3", w.env.root, "{\"type\":\"session.usage_record\",\"data\":{\"inputTokens\":7,\"outputTokens\":3}}");
        // another repo's session and a session with no usage lines
        session("elsewhere", w.tmp.resolve("other-repo"), usageEvent(5555, 5555, 0, 0, 0));
        session("quiet", w.env.root, "{\"type\":\"assistant.message\",\"data\":{\"content\":\"hi\"}}");

        String html = page();
        String term = section(html, "terminal-runs");
        assertThat(term).contains("every session in this repo that this UI did not start", "3 sessions in all");
        assertThat(term).contains(">term-1<", ">term-2<", ">term-3<")
                .doesNotContain("ui-session").doesNotContain("elsewhere").doesNotContain(">quiet<");
        assertThat(cells(term, "terminal-total")).containsExactly(
                "3 sessions in all", "1,307", "133", "not reported");
        // each session's own totals
        Matcher t1 = Pattern.compile("<tr class=\"terminal\">\\s*<td class=\"mono break\">term-1</td>(.*?)</tr>", Pattern.DOTALL)
                .matcher(term);
        assertThat(t1.find()).isTrue();
        assertThat(t1.group(1).replaceAll("<[^>]+>", "|").replaceAll("\\s+", " ").replaceAll("(\\| ?)+", "|"))
                .endsWith("|300|30|not reported|");
        // the stage table is untouched by them
        assertThat(row(html, "stage-4")).contains("10");
    }

    /** B-21: AI credits are summed per stage and feature; a run without them adds nothing, and the page says how many. */
    @Test
    void aiCreditsAreSummedWithTheirPriceAndTheMostExpensiveRunsComeFirst() throws Exception {
        UsageLine a = new UsageLine("2026-12-14T10:00:00Z", FEATURE, 8, "S-1", "P1-T1", "aisdlc:builder", "sess-a", "m",
                100, 10, 0, 0, 0, 1.0, 20.1778, 9, 1000, "ui", "idle");
        UsageLine b = new UsageLine("2026-12-14T10:05:00Z", FEATURE, 8, "S-2", "P1-T2", "aisdlc:builder", "sess-b", "m",
                900, 10, 0, 0, 0, 1.0, 112.5, 4, 1000, "ui", "idle");
        record(a, b, line(9, "S-3", null, "aisdlc:reviewer", "sess-c", "m", 1, 1, 0, 0, 0, 1.0, 1000, "idle"));
        String html = page();
        assertThat(row(html, "stage-8-P1")).endsWith("133");
        assertThat(row(html, "stage-9")).endsWith("not reported");
        assertThat(html).contains("133 AI credits", "USD 1.33, without 1 runs that have no figure").doesNotContain("by tokens");
        String top = section(html, "top-runs");
        assertThat(top.indexOf(">113<")).as("the dearest first").isPositive().isLessThan(top.indexOf(">20.2<"));
        // the line keeps its credits through the file
        assertThat(new UsageRecorder(w.env.engine.paths()).read(FEATURE)).extracting(UsageLine::aiCredits)
                .containsExactly(20.1778, 112.5, null);
    }

    /** B-21: CLI 1.0.96 nests a usage record's figures under data.usage, with the credits in copilotUsage. */
    @Test
    void aTerminalUsageRecordIsReadFromItsNestedUsageWithItsCredits() throws Exception {
        session("term-n", w.env.root, "{\"type\":\"session.usage_record\",\"data\":{\"usage\":{\"model\":\"m\","
                + "\"inputTokens\":15291,\"outputTokens\":116,\"cacheReadTokens\":5540,\"cacheWriteTokens\":9747,"
                + "\"reasoningTokens\":0,\"cost\":1.0,\"initiator\":\"user\",\"copilotUsage\":{\"totalNanoAiu\":2608950000}}}}",
                "{\"type\":\"session.usage_record\",\"data\":{\"usage\":{\"inputTokens\":9,\"outputTokens\":1,"
                + "\"initiator\":\"agent\",\"copilotUsage\":{\"totalNanoAiu\":1391050000}}}}");
        String term = section(page(), "terminal-runs");
        assertThat(cells(term, "terminal-total")).containsExactly(
                "1 session", "15,300", "117", "4.0");
    }

    // ---- unknown names ----

    @Test
    void anUnknownRepoOrFeatureIsNotFound() throws Exception {
        mvc.perform(get("/r/000000000000/f/" + FEATURE + "/usage")).andExpect(status().isNotFound());
        mvc.perform(get("/r/" + RepoRegistry.idOf(w.env.root) + "/f/no-such-feature/usage")).andExpect(status().isNotFound());
        mvc.perform(get("/r/" + RepoRegistry.idOf(w.env.root) + "/f/Not_A_Feature/usage")).andExpect(status().isNotFound());
    }

    // ---- why a run ran, and what made runs repeat ----

    @Test
    void theRecordsSayWhyARunRanAndWhatMadeRunsRepeat() {
        aisdlc.core.FeatureState s = new aisdlc.core.FeatureState();
        s.feature = FEATURE;
        aisdlc.core.FeatureState.Work w = new aisdlc.core.FeatureState.Work();
        w.kind = "task";
        for (int i = 1; i <= 3; i++) {
            aisdlc.core.FeatureState.Attempt a = new aisdlc.core.FeatureState.Attempt();
            a.n = i;
            a.step = "S-" + i;
            a.agent = i == 3 ? "aisdlc:builder-opus" : "aisdlc:builder";
            a.result = i == 3 ? "green" : "red";
            a.counted = true;
            w.attempts.add(a);
            java.util.Map<String, Object> d = new java.util.LinkedHashMap<>();
            d.put("id", "S-" + i);
            d.put("kind", "agent");
            d.put("stage", 8);
            d.put("agent", a.agent);
            d.put("work", "P1-T2");
            s.history.add(new aisdlc.core.FeatureState.HistoryEntry("2026-12-13T10:0" + i + ":00Z", "step.issued", d));
        }
        s.work.put("P1-T2", w);
        List<UsageLine> lines = List.of(line(8, "S-1", "P1-T2", "aisdlc:builder", "a", "m", 3, 0, 0, 0, 0, 0, 1, "idle"),
                line(8, "S-2", "P1-T2", "aisdlc:builder", "b", "m", 2, 0, 0, 0, 0, 0, 1, "idle"),
                line(8, "S-3", "P1-T2", "aisdlc:builder-opus", "c", "m", 1, 0, 0, 0, 0, 0, 1, "idle"));
        UsagePage p = UsagePage.of("/r/x/f/" + FEATURE, s, lines, aisdlc.ui.web.trail.Trail.of("/r/x/f/" + FEATURE, s, lines,
                List.of(), List.of(), List.of()), "aisdlc:builder-opus");
        assertThat(p.runs()).extracting(UsagePage.Run::why).containsExactly("First attempt on the task",
                "Again, after 1 failed attempt on the task", "The second builder agent, after 2 failed attempts on the task");
        assertThat(p.top()).extracting(r -> r.line().step()).containsExactly("S-1", "S-2", "S-3");
        assertThat(p.repeats()).extracting(r -> r.what() + ": " + r.text()).containsExactly("Failed build attempts: 2, on P1-T2",
                "Moves to the second builder agent: 1", "Documents sent back by you: None", "Code review rounds: None yet");
    }

    @Test
    void theFiguresAreWrittenAsPeopleWriteThem() {
        assertThat(UsagePage.n(771700)).isEqualTo("771,700");
        assertThat(UsagePage.credits(null)).isEqualTo("not reported");
        assertThat(UsagePage.credits(3.19)).isEqualTo("3.2");
        assertThat(UsagePage.credits(1438.6)).isEqualTo("1,439");
        assertThat(UsagePage.usd(375.0)).isEqualTo("USD 3.75");
        assertThat(UsagePage.took(3_723_000)).isEqualTo("1 h 2 min");
    }
}
