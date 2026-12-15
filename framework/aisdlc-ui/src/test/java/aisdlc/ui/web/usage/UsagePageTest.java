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
    void fixtureLinesAreSummedPerStageAndPerFeature() throws Exception {
        record(
                line(4, "S-1", null, "aisdlc:griller", "sess-a", "claude-sonnet-5.5", 1000, 200, 500, 10, 30, 1.0, 65_000, "idle"),
                line(8, "S-2", "P1-T1", "aisdlc:builder", "sess-b", "claude-sonnet-5.5", 2000, 400, 800, 20, 40, 2.5, 120_000, "idle"),
                line(8, "S-3", "P1-T2", "aisdlc:builder", "sess-c", "claude-opus-5", 3000, 600, 1200, 30, 50, 3.25, 3_723_000, "error"),
                line(9, "S-4", null, "aisdlc:reviewer", "sess-d", "claude-sonnet-5.5", 100, 20, 0, 0, 0, 0.5, 6_000, "idle"));
        String html = page();

        // per agent step: agent, model, the five token counts, cost, time, outcome
        Matcher steps = Pattern.compile("<tr class=\"step\">(.*?)</tr>", Pattern.DOTALL).matcher(html);
        List<String> rows = new java.util.ArrayList<>();
        while (steps.find()) {
            rows.add(steps.group(1).replaceAll("<[^>]+>", "|").replaceAll("\\s+", " ").replaceAll("(\\| ?)+", "|").strip());
        }
        assertThat(rows).hasSize(4);
        assertThat(rows.get(2)).isEqualTo("|S-3|P1-T2|aisdlc:builder|claude-opus-5|3000|600|1200|30|50|3.25|n/a|1h 02m 03s|error|");

        // stage 8: two steps summed
        String s8 = section(html, "stage-8");
        assertThat(s8).contains("Stage <span>8</span>: <span>build</span>");
        assertThat(cells(s8, "stage-total")).containsExactly("Stage total (2 steps)", "5000", "1000", "2000", "50", "90",
                "5.75", "n/a", "1h 04m 03s", "");
        assertThat(cells(section(html, "stage-4"), "stage-total")).contains("1000", "200", "500", "10", "30", "1.0", "1m 05s");
        assertThat(cells(section(html, "stage-9"), "stage-total")).contains("100", "20", "0", "0", "0", "0.5", "6s");

        // the feature total over every stage
        Matcher total = Pattern.compile("id=\"feature-total\".*?<tbody>\\s*<tr>(.*?)</tr>", Pattern.DOTALL).matcher(html);
        assertThat(total.find()).isTrue();
        assertThat(total.group(1).replaceAll("<[^>]+>", "|").replaceAll("\\s+", " ").replaceAll("(\\| ?)+", "|").strip())
                .isEqualTo("|4|6100|1220|2500|60|120|7.25|n/a|1h 05m 14s|");
        assertThat(html).doesNotContain("id=\"no-usage\"");
    }

    @Test
    void briefSizesAreShownPerStageWithTheOnesOverTheLimit() throws Exception {
        // slice 2 (DD-31 rule 4): from step.issued's briefChars and the brief.large warnings
        w.env.engine.store().update(FEATURE, s -> {
            s.history.removeIf(h -> "step.issued".equals(h.event) || "brief.large".equals(h.event));
            for (Object[] b : new Object[][] {{"B-1", 4, 1200}, {"B-2", 4, 70000}, {"B-3", 8, 5000}}) {
                java.util.Map<String, Object> d = new java.util.LinkedHashMap<>();
                d.put("id", b[0]);
                d.put("kind", "agent");
                d.put("stage", b[1]);
                d.put("agent", "aisdlc:griller");
                d.put("briefChars", b[2]);
                d.put("briefLines", 40);
                s.history.add(new aisdlc.core.FeatureState.HistoryEntry("2026-12-13T10:00:00Z", "step.issued", d));
            }
            s.history.add(new aisdlc.core.FeatureState.HistoryEntry("2026-12-13T10:00:00Z", "brief.large",
                    new java.util.LinkedHashMap<>(java.util.Map.of("id", "B-2", "briefChars", 70000, "maxChars", 60000))));
        });
        String html = page();
        assertThat(html).contains("id=\"brief-sizes\"").doesNotContain("id=\"no-briefs\"");
        String table = html.substring(html.indexOf("id=\"brief-sizes\""), html.indexOf("id=\"terminal-runs\""));
        assertThat(table).contains("<td>2</td>", "<td>71200</td>", "<td>70000</td>", "<td>1</td>", "<td>5000</td>");
        BriefSizes sizes = BriefSizes.of(w.env.engine.store().read(FEATURE));
        assertThat(sizes.rows()).extracting(BriefSizes.Row::stage).containsExactly(4, 8);
        assertThat(sizes.rows().get(0).overLimit()).isEqualTo(1);
        assertThat(sizes.rows().get(1).overLimit()).isZero();
        w.env.engine.store().update(FEATURE, s -> s.history.removeIf(h -> "step.issued".equals(h.event)
                || "brief.large".equals(h.event)));
        assertThat(page()).contains("id=\"no-briefs\"");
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
        assertThat(cells(section(html, "stage-8"), "stage-total")).contains("1", "2", "3", "4", "5");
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
        assertThat(term).contains("from the CLI's session log", "Total of <span>3</span> sessions");
        assertThat(term).contains(">term-1<", ">term-2<", ">term-3<")
                .doesNotContain("ui-session").doesNotContain("elsewhere").doesNotContain(">quiet<");
        assertThat(cells(term, "terminal-total")).containsExactly(
                "Total of 3 sessions (from the CLI's session log)", "1307", "133", "110", "11", "3", "n/a");
        // each session's own totals
        Matcher t1 = Pattern.compile("<tr class=\"terminal\">\\s*<td class=\"mono\">term-1</td>(.*?)</tr>", Pattern.DOTALL)
                .matcher(term);
        assertThat(t1.find()).isTrue();
        assertThat(t1.group(1).replaceAll("<[^>]+>", "|").replaceAll("\\s+", " ").replaceAll("(\\| ?)+", "|"))
                .endsWith("|2|300|30|110|11|3|n/a|");
        // the stage table is untouched by them
        assertThat(cells(section(html, "stage-4"), "stage-total")).contains("10", "10");
    }

    /** B-21: AI credits are summed per step, stage and feature; a line without them reads n/a and adds nothing. */
    @Test
    void aiCreditsAreShownAndSummedBesidePremiumRequests() throws Exception {
        UsageLine a = new UsageLine("2026-12-14T10:00:00Z", FEATURE, 8, "S-1", "P1-T1", "aisdlc:builder", "sess-a", "m",
                100, 10, 0, 0, 0, 1.0, 20.1778, 9, 1000, "ui", "idle");
        UsageLine b = new UsageLine("2026-12-14T10:05:00Z", FEATURE, 8, "S-2", "P1-T2", "aisdlc:builder", "sess-b", "m",
                100, 10, 0, 0, 0, 1.0, 12.5, 4, 1000, "ui", "idle");
        record(a, b, line(9, "S-3", null, "aisdlc:reviewer", "sess-c", "m", 1, 1, 0, 0, 0, 1.0, 1000, "idle"));
        String html = page();
        assertThat(html).contains("<th>Premium requests</th><th>AI credits</th>");
        assertThat(cells(section(html, "stage-8"), "stage-total")).contains("2.0", "32.68");
        assertThat(cells(section(html, "stage-9"), "stage-total")).contains("1.0", "n/a");
        Matcher total = Pattern.compile("id=\"feature-total\".*?<tbody>\\s*<tr>(.*?)</tr>", Pattern.DOTALL).matcher(html);
        assertThat(total.find()).isTrue();
        assertThat(total.group(1)).contains(">3.0<", ">32.68<");
        // the line keeps its credits through the file
        assertThat(new UsageRecorder(w.env.engine.paths()).read(FEATURE)).extracting(UsageLine::aiCredits)
                .containsExactly(20.1778, 12.5, null);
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
                "Total of 1 sessions (from the CLI's session log)", "15300", "117", "5540", "9747", "0", "4.00");
    }

    // ---- unknown names ----

    @Test
    void anUnknownRepoOrFeatureIsNotFound() throws Exception {
        mvc.perform(get("/r/000000000000/f/" + FEATURE + "/usage")).andExpect(status().isNotFound());
        mvc.perform(get("/r/" + RepoRegistry.idOf(w.env.root) + "/f/no-such-feature/usage")).andExpect(status().isNotFound());
        mvc.perform(get("/r/" + RepoRegistry.idOf(w.env.root) + "/f/Not_A_Feature/usage")).andExpect(status().isNotFound());
    }

    // ---- the table on its own ----

    @Test
    void theTableGroupsByStageInOrderAndFormatsCostAndTime() {
        UsageTable t = UsageTable.of(List.of(
                line(9, "S-4", null, "r", "s4", "m", 1, 1, 1, 1, 1, 0.1, 1, "idle"),
                line(4, "S-1", null, "g", "s1", "m", 2, 2, 2, 2, 2, 0.2, 2, "idle"),
                line(9, "S-5", null, "r", "s5", "m", 3, 3, 3, 3, 3, 0.3, 3, "idle")));
        assertThat(t.stages()).extracting(UsageTable.StageGroup::stage).containsExactly(4, 9);
        assertThat(t.stages().get(1).totals().input()).isEqualTo(4);
        assertThat(t.stages().get(1).totals().costText()).isEqualTo("0.4");
        assertThat(t.total().steps()).isEqualTo(3);
        assertThat(t.total().reasoning()).isEqualTo(6);
        assertThat(UsageTable.of(List.of()).empty()).isTrue();
        assertThat(UsageTable.time(0)).isEqualTo("0s");
        assertThat(UsageTable.time(59_999)).isEqualTo("59s");
        assertThat(UsageTable.time(61_000)).isEqualTo("1m 01s");
        assertThat(UsageTable.time(3_661_000)).isEqualTo("1h 01m 01s");
        assertThat(UsageTable.cost(0)).isEqualTo("0.0");
        assertThat(UsageTable.cost(12.3456789)).isEqualTo("12.3457");
    }
}
