package aisdlc.ui.web.knowledge;

import aisdlc.core.FeatureState;
import aisdlc.core.Locations;
import aisdlc.core.TextFiles;
import aisdlc.core.UserHome;
import aisdlc.engine.ReviewFindings;
import aisdlc.engine.SampleStory;
import aisdlc.engine.TestEnv;
import aisdlc.ui.FakeBrowser;
import aisdlc.ui.RepoRegistry;
import aisdlc.ui.TestUi;
import aisdlc.ui.UiContext;
import aisdlc.ui.UiEngines;
import aisdlc.ui.UiSettings;
import aisdlc.ui.web.features.FeatureTargets;
import aisdlc.ui.web.stages.StageController;
import aisdlc.ui.web.stages.StagePages;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

/**
 * The knowledge screens' world (slice 2, 8.7): a temp git repo with the sample story's feature, a team kit whose
 * {@code knowledge/} folder holds the five sample microskills (so the UI's engine has a catalogue), the UI's own
 * {@link UiContext} on them, and fixture data: the feature's matches in the state, {@code clarifications.md} with its
 * {@code ## Knowledge applied}, {@code plan.md} with a task's {@code Uses}, the build's task knowledge, a gap, a review that
 * marks a skill changed, and findings that cite a rule. The runner is not here: a test mocks {@code UiRunners}.
 */
@TestConfiguration(proxyBeanMethods = false)
@Import({RepoRegistry.class, UiEngines.class, FeatureTargets.class, StagePages.class, StageController.class})
public class KnowledgeEnv {

    static final String F = TestEnv.FEATURE;
    static final String HOSTILE = "</script><script>alert(1)</script><img src=x onerror=alert(1)>";

    /** The planner's {@code Uses} of P1-T2: one skill with its reason, and an ID the catalogue does not hold. */
    static final String USES = "  - Uses: `concurrency.parallel-calls` (calls run side by side, at once), not.a-skill\n";

    /** The temp folder, the team kit, the engine's test environment and the repo's URL ID. */
    public static final class World implements AutoCloseable {
        public final Path tmp;
        public final Path team;
        public final TestEnv env;
        public final UserHome home;
        public final String repoId;
        private boolean started;

        World() {
            try {
                this.tmp = Files.createTempDirectory("aisdlc-ui-knowledge");
                this.team = TestEnv.teamKitWithSamples(tmp);
                this.env = new TestEnv(tmp, false, team);
                this.home = UserHome.of(tmp.resolve("user-home"));
                this.repoId = RepoRegistry.idOf(env.root);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        /**
         * The feature with no knowledge at all ({@code knowledge} null), at {@code stage}, with the sample's
         * {@code clarifications.md} (with a {@code ## Knowledge applied} section) and {@code plan.md} (P1-T2 has
         * {@code Uses}), two phases with their tasks, and the reviewers' findings of P1 (one cites a rule). The catalogue
         * is there: only the state says the feature has no knowledge.
         */
        public void plain(int stage) throws IOException {
            if (!started) {
                env.readyForGrill();
                started = true;
            }
            Path dir = env.featureDir();
            TextFiles.write(dir.resolve("clarifications.md"), SampleStory.clarifications(env) + "\n## Knowledge applied\n\n"
                    + "- integration.carrier-gateway (team): alias \"carrier gateway\" in design chunk tracking\n"
                    + "- security.token-service (team): required by integration.carrier-gateway\n");
            String plan = SampleStory.plan(env);
            String tests = "  - Tests: OrderStatusContractTest, StatusDerivationTest#shippedAndDelivered\n";
            if (!plan.contains(tests)) {
                throw new IllegalStateException("the sample plan changed: P1-T2's Tests line is not there");
            }
            TextFiles.write(dir.resolve("plan.md"), plan.replace(tests, tests + USES));
            Files.deleteIfExists(env.engine.paths().reviewFindingsJson(F, 1));
            env.engine.store().update(F, s -> {
                s.stage = stage;
                s.phase = stage >= 8 ? 1 : 0;
                s.knowledge = null;
                s.openStep = null;
                s.run = null;
                s.phases.clear();
                s.work.clear();
                s.prs.clear();
                s.history.removeIf(h -> "state.advance".equals(h.event));
                if (stage >= 8) {
                    s.phases.add(phase("P1", "Contract tests and the order lookup"));
                    s.phases.add(phase("P2", "Search"));
                    s.work.put("P1-T1", work("P1", "done"));
                    s.work.put("P1-T2", work("P1", "open"));
                }
            });
            if (stage >= 8) {
                ReviewFindings f = new ReviewFindings("P1");
                f.findings.add(finding("F-1", ReviewFindings.BLOCKING, ReviewFindings.OPEN, "P1-T2",
                        "security.endpoint-auth:M2", "The status endpoint allows every request " + HOSTILE));
                f.findings.add(finding("F-2", ReviewFindings.NON_BLOCKING, ReviewFindings.OPEN, "P1-T2", null,
                        "A plain finding"));
                f.findings.add(finding("F-3", ReviewFindings.NON_BLOCKING, ReviewFindings.OPEN, null,
                        "resilience.timeouts:M1", "No read timeout on the carrier call"));
                f.findings.add(finding("F-4", ReviewFindings.BLOCKING, ReviewFindings.RESOLVED, "P1-T2",
                        "security.endpoint-auth:M3", "A closed one"));
                f.write(env.engine.paths(), F);
            }
        }

        /**
         * As {@link #plain}, with the knowledge the jar would have recorded: three feature matches (the record lists two),
         * P1-T2's brief, a gap, and P1's review that marks {@code security.endpoint-auth} changed since the build.
         */
        public void full(int stage) throws IOException {
            plain(stage);
            env.engine.store().update(F, s -> {
                FeatureState.Knowledge k = s.knowledgeOrNew();
                k.applied.add(applied("integration.carrier-gateway", "alias",
                        "alias \"carrier gateway\" in design chunk tracking " + HOSTILE));
                k.applied.add(applied("security.token-service", "requires", "required by integration.carrier-gateway"));
                k.applied.add(applied("resilience.timeouts", "requires", "required by integration.carrier-gateway"));
                if (stage >= 8) {
                    FeatureState.TaskKnowledge tk = new FeatureState.TaskKnowledge();
                    tk.brief.add(brief("security.endpoint-auth", "rule"));
                    tk.brief.add(brief("concurrency.parallel-calls", "planner"));
                    tk.brief.add(brief("resilience.timeouts", "requires"));
                    tk.commits.put("team", null);
                    tk.at = "2026-12-13T10:00:00Z";
                    k.tasks.put("P1-T2", tk);
                    FeatureState.Gap g = new FeatureState.Gap();
                    g.task = "P1-T2";
                    g.id = "integration.carrier-gateway";
                    g.source = "team";
                    g.matchedBy = "code";
                    g.where = "code token \"RestClient\" in src/main/java/com/example/Client.java";
                    g.at = "2026-12-13T10:00:00Z";
                    k.gaps.add(g);
                    FeatureState.ReviewKnowledge rk = new FeatureState.ReviewKnowledge();
                    rk.round = 1;
                    rk.changed.add("security.endpoint-auth");
                    rk.at = "2026-12-13T10:00:00Z";
                    k.reviews.put("P1", rk);
                }
            });
        }

        /** The feature's state. */
        public FeatureState state() {
            return env.state();
        }

        public String base() {
            return "/r/" + repoId + "/f/" + F;
        }

        @Override
        public void close() {
            TestUi.deleteTree(tmp);
        }
    }

    static FeatureState.Applied applied(String id, String by, String where) {
        FeatureState.Applied a = new FeatureState.Applied();
        a.id = id;
        a.source = "team";
        a.sha256 = "0".repeat(64);
        a.matchedBy = by;
        a.where = where;
        a.at = "2026-12-13T10:00:00Z";
        return a;
    }

    static FeatureState.BriefSkill brief(String id, String origin) {
        FeatureState.BriefSkill b = new FeatureState.BriefSkill();
        b.id = id;
        b.source = "team";
        b.sha256 = "0".repeat(64);
        b.origin = origin;
        return b;
    }

    static FeatureState.Waiver waiver(String id, String task, String rule, String reason) {
        FeatureState.Waiver w = new FeatureState.Waiver();
        w.id = id;
        w.task = task;
        w.rule = rule;
        w.reason = reason;
        w.at = "2026-12-13T10:00:00Z";
        return w;
    }

    private static FeatureState.Phase phase(String id, String title) {
        FeatureState.Phase p = new FeatureState.Phase();
        p.id = id;
        p.title = title;
        p.branch = "aisdlc/" + F + "/" + id.toLowerCase(java.util.Locale.ROOT);
        return p;
    }

    private static FeatureState.Work work(String phase, String status) {
        FeatureState.Work w = new FeatureState.Work();
        w.kind = "task";
        w.phase = phase;
        w.status = status;
        return w;
    }

    private static ReviewFindings.Finding finding(String id, String severity, String status, String task, String rule,
                                                  String title) {
        ReviewFindings.Finding x = new ReviewFindings.Finding();
        x.id = id;
        x.round = 1;
        x.severity = severity;
        x.status = status;
        x.task = task;
        x.rule = rule;
        x.title = title;
        return x;
    }

    @Bean(destroyMethod = "close")
    World knowledgeWorld() {
        return new World();
    }

    @Bean(UiContext.BEAN)
    UiContext uiContext(World w) {
        Locations locations = Locations.of(w.env.platformHome, w.team, w.home.root());
        UiSettings settings = UiSettings.load(locations).requireValid();
        return new UiContext(w.home, locations, w.env.clock, settings, 0, w.env.root, "test", false, new FakeBrowser(),
                new PrintStream(new java.io.ByteArrayOutputStream()), ctx -> { });
    }
}
