package aisdlc.engine;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.build.PrecheckResult;
import aisdlc.build.PrecheckService;
import aisdlc.build.cli.PrecheckCommand;
import aisdlc.contract.cli.ContractCommand;
import aisdlc.core.Clock;
import aisdlc.core.Config;
import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.TextFiles;
import aisdlc.core.TreeState;
import aisdlc.engine.cli.ModeCommand;
import aisdlc.engine.cli.PlanCommand;
import aisdlc.engine.cli.StateCommand;
import aisdlc.engine.cli.StepCommand;
import aisdlc.engine.cli.TaskCommand;
import aisdlc.guard.GuardDecision;
import aisdlc.guard.GuardRules;
import aisdlc.guard.GuardState;
import aisdlc.guard.HookInput;
import aisdlc.guard.RepoContext;
import aisdlc.questions.cli.QuestionsCommand;
import aisdlc.vcs.cli.PrCommand;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;
import picocli.CommandLine.Command;

/**
 * {@link HumanActions} (slice 1c, 6.7; O-87; WP28): one method for each human-only command of the guard's list, and each
 * records what its CLI command records. Each record test runs the command through Picocli in one repo and the method in
 * a twin repo set up the same way, then compares what the jar left in both: the state, the feature's documents, the
 * files under {@code .aisdlc/local} and the commits, with times, random IDs, hashes and the repos' own paths masked.
 */
class HumanActionsTest {

    static final String F = TestEnv.FEATURE;

    /** Each human-only command of the guard's list ({@link GuardRules#HUMAN_ONLY_COMMANDS}) and the button's method. */
    static final Map<String, String> BUTTONS = Map.ofEntries(
            entry("state advance", "advance"),
            entry("state advance --override <reason>", "advance"),
            entry("state skip <stage> --reason <reason>", "skip"),
            entry("state accept-edit <file> --reason <reason>", "acceptEdit"),
            entry("questions import <file>", "questionsImport"),
            entry("mode full", "modeFull"),
            entry("step --abandon", "abandon"),
            entry("step --abandon --adopt", "abandon"),
            entry("precheck --force", "precheckForce"),
            entry("task done <task> --by-hand", "taskDoneByHand"),
            entry("plan revise --reason <reason>", "planRevise"),
            entry("plan revise --split <task> --reason <reason>", "planSplit"),
            entry("pr record <n>", "prRecord"),
            entry("pr merged <n> --outcome <outcome>", "prMerged"),
            entry("knowledge waive <id> --reason <reason>", "knowledgeWaive"),  // slice 2, DD-28
            entry("needs done <task>", "needsDone"),                          // slice 2, DD-30
            entry("conflict undo", "conflictUndo"),                           // DD-33
            entry("restack", "restack"),                                      // D-089
            entry("sync", "sync"),                                            // D-089
            entry("cleanup", "cleanup"),                                      // D-089
            entry("cleanup <feature>", "cleanup"));                           // D-089

    @TempDir
    Path tmp;

    @BeforeEach
    void setUp() {
        System.setProperty("AISDLC_HOME", platformHome().toString()); // the commands find the platform home here
    }

    @AfterEach
    void tearDown() {
        System.clearProperty("AISDLC_HOME");
    }

    static Path platformHome() {
        return Path.of(System.getProperty("basedir", ".")).resolve("../platform").toAbsolutePath().normalize();
    }

    // ---- one method per human-only command ----

    @Test
    void thereIsOneMethodForEachHumanOnlyCommandOfTheGuard() {
        assertThat(BUTTONS.keySet()).containsExactlyInAnyOrderElementsOf(GuardRules.HUMAN_ONLY_COMMANDS);
        Clock clock = Clock.fixed(Instant.parse("2026-12-13T10:00:00Z"));
        GuardState.write(tmp, null, null);
        for (Map.Entry<String, String> e : BUTTONS.entrySet()) {
            GuardDecision d = GuardRules.decide(HookInput.of("powershell", "aisdlc " + e.getKey(), List.of(), ""),
                    RepoContext.of(tmp, clock));
            assertThat(d.kind()).as("the guard asks for " + e.getKey()).isEqualTo(GuardDecision.Kind.ASK);
            assertThat(publicMethods(e.getValue())).as("HumanActions." + e.getValue() + " for " + e.getKey()).isNotEmpty()
                    .allSatisfy(m -> assertThat(m.getParameterTypes()[0]).as("the feature comes first").isEqualTo(String.class));
        }
        // the other buttons that run a jar command (6.7): ingest and pin through a path field
        for (String other : List.of("ingest", "contractPin")) {
            assertThat(publicMethods(other)).as(other).isNotEmpty();
        }
        // and nothing else: every public method is a button (or the engine it works on)
        List<String> all = new ArrayList<>(BUTTONS.values());
        all.addAll(List.of("ingest", "contractPin", "engine"));
        // slice 2's stage 1 buttons (DD-26): the developer's commands, not human-only
        all.addAll(List.of("inputAdd", "inputAddUrl", "inputRemove", "inputDone", "noteAdd", "noteWithdraw"));
        for (Method m : HumanActions.class.getDeclaredMethods()) {
            if (Modifier.isPublic(m.getModifiers())) {
                assertThat(all).as("public method " + m.getName()).contains(m.getName());
            }
        }
    }

    private static List<Method> publicMethods(String name) {
        return Arrays.stream(HumanActions.class.getDeclaredMethods())
                .filter(m -> m.getName().equals(name) && Modifier.isPublic(m.getModifiers())).toList();
    }

    // ---- each records what its command records ----

    @Test
    void advanceSkipAndModeFullRecordWhatTheirCommandsRecord() throws Exception {
        Twin t = new Twin("lifecycle");
        t.both(env -> env.start("understand"));
        t.same("the twins start the same");

        t.ok("state", "advance");
        assertThat(t.actions.advance(F, null).ok()).isTrue();
        t.same("state advance");

        // stage 1 without a design: the exit check fails, and nothing is recorded
        assertThat(t.cmd("state", "advance")).isEqualTo(1);
        assertThat(t.actions.advance(F, null).status()).isEqualTo("failed");
        t.same("a failed state advance");

        t.ok("state", "advance", "--override", "the design comes later");
        assertThat(t.actions.advance(F, "the design comes later").overridden()).isTrue();
        t.same("state advance --override");

        t.ok("state", "skip", "3", "--reason", "no contract check yet");
        t.actions.skip(F, 3, "no contract check yet");
        t.same("state skip");

        t.ok("mode", "full");
        assertThat(t.actions.modeFull(F)).contains("mode full");
        t.same("mode full");
        assertThat(t.ui.state().mode).isEqualTo("full");
    }

    @Test
    void ingestPinAbandonAndImportRecordWhatTheirCommandsRecord() throws Exception {
        Twin t = new Twin("grill");
        t.both(TestEnv::start);
        t.ok("ingest", t.cli.resource("order-status-api-design.docx").toString());
        t.actions.ingest(F, t.ui.resource("order-status-api-design.docx"));
        t.same("ingest");
        t.ok("contract", "pin", t.cli.resource("orders-api.yaml").toString());
        assertThat(t.actions.contractPin(F, t.ui.resource("orders-api.yaml"), null).name()).isEqualTo("orders-api");
        t.same("contract pin");

        t.both(env -> {
            env.checkContract();
            env.setStage(4);
            assertThat(env.steps.step(F, "cli", false).kind).isEqualTo("agent");
        });
        t.ok("step", "--abandon");
        assertThat(t.actions.abandon(F, false)).contains("Ended the open run");
        t.same("step --abandon");
        assertThat(t.ui.state().openStep).isNull();

        t.both(env -> env.questions().add(List.of(TestEnv.q("What is the cancel window?", "ba", true, "high"))));
        Path returned = t.cli.outside.resolve("returned.md");
        TextFiles.write(returned, answered(t.cli.questions().export().markdown()));
        String uiReturned = answered(t.ui.questions().export().markdown());
        t.ok("questions", "import", returned.toString());
        assertThat(t.actions.questionsImport(F, uiReturned).imported()).containsExactly("GQ-001");
        t.same("questions import");
        assertThat(t.ui.get("GQ-001").answer.by).isEqualTo("A. Analyst");
    }

    /** The exported file with GQ-001 answered by a BA, as it comes back. */
    static String answered(String md) {
        int s = md.indexOf("### GQ-001");
        int answerAt = md.indexOf("Answer:\n", s);
        int byAt = md.indexOf("Answered by:\n", s);
        return md.substring(0, answerAt) + "Answer: Until the carrier has it.\nAnswered by: A. Analyst\n"
                + md.substring(byAt + "Answered by:\n".length());
    }

    @Test
    void precheckForceAndTaskDoneByHandRecordWhatTheirCommandsRecord() throws Exception {
        Twin t = new Twin("build");
        t.both(env -> {
            env.start();
            TextFiles.write(env.root.resolve(".gitignore"), "target/\n");
            TextFiles.write(env.root.resolve("mvnw.cmd"), "@echo off\n");
            TextFiles.write(env.root.resolve("mvnw"), "#!/bin/sh\n");
            env.git.run("add", "-A");
            env.git.commit("service");
            BuildFakes.readyForBuild(env, false);
            env.git.createAndCheckout(BuildFakes.P1, null);
            BuildFakes.write(env, BuildFakes.STATUS, "class Status { }\n");
        });
        t.ok("precheck", "--force");
        List<String> lines = new ArrayList<>();
        PrecheckService.Outcome out = t.actions.precheckForce(F, lines::add);
        assertThat(out.result().forced).isTrue();
        assertThat(lines).as("Maven's lines stream to the listener").contains("[INFO] BUILD SUCCESS");
        assertThat(t.uiMaven.runs()).isEqualTo(1);
        assertThat(t.cliMaven.runs()).isEqualTo(1);
        t.same("precheck --force");
        assertThat(t.ui.state().prechecks).singleElement().satisfies(p -> assertThat(p.id).isEqualTo(out.result().id));
        assertThat(t.ui.state().mechanical).isNull();

        if (!out.result().green()) {
            // the plan names tests the fake does not run; a green check of the tree, as the developer's own precheck
            t.both(env -> greenPrecheck(env, "PC-0002"));
        }
        t.ok("task", "done", "P1-T1", "--by-hand");
        TaskCommits.Done d = t.actions.taskDoneByHand(F, "P1-T1");
        assertThat(d.finishedBy()).isEqualTo("developer");
        t.same("task done --by-hand");
        assertThat(BuildFakes.message(t.ui, d.commit())).isEqualTo("P1-T1: Status of a known order");
    }

    static void greenPrecheck(TestEnv env, String id) {
        PrecheckResult r = new PrecheckResult();
        r.id = id;
        r.at = "2026-12-13T10:00:00Z";
        r.feature = F;
        r.branch = env.git.currentBranch();
        r.head = env.git.headCommit();
        r.treeHash = new TreeState(env.root).hash(F);
        r.by = PrecheckResult.BY_COMMAND;
        r.result = PrecheckResult.GREEN;
        r.maven.command = List.of("mvnw.cmd", "-B", "-ntp", "clean", "verify");
        r.contract.mode = "on";
        new aisdlc.build.BuildStore(env.engine.paths()).write(r);
    }

    @Test
    void planReviseSplitAndAcceptEditRecordWhatTheirCommandsRecord() throws Exception {
        Twin t = new Twin("docs");
        t.both(env -> {
            env.start();
            env.ingest();
            env.pin();
            env.checkContract();
            TextFiles.write(env.featureDir().resolve("clarifications.md"), Support.validClarifications(env));
            env.setStage(6);
            DocsFixture.writePlan(env, DocsFixture.validPlan(env));
            env.engine.store().update(F, s -> s.plan.attempts = 1);
            DocsFixture.commitDocs(env, "docs");
            TextFiles.write(env.featureDir().resolve("reviews/plan.md"), "Split the lookup.\n");
        });
        t.ok("plan", "revise");
        assertThat(t.actions.planRevise(F, null)).isEqualTo("REV-001");
        t.same("plan revise");

        t.both(env -> env.engine.store().update(F, s -> s.plan.pendingRevise = null));
        t.ok("plan", "revise", "--split", "P1-T2", "--reason", "too big for one run");
        assertThat(t.actions.planSplit(F, "P1-T2", "too big for one run")).isEqualTo("REV-001");
        t.same("plan revise --split");

        // clarifications.md locked, then edited by hand
        t.both(env -> {
            env.engine.store().update(F, s -> s.plan.pendingRevise = null);
            new DocumentLocks(env.engine).accept(F, DocumentLocks.CLARIFICATIONS);
            env.engine.store().update(F, s -> s.documents.clarifications.lockedAt = env.clock.iso());
            Path c = env.featureDir().resolve("clarifications.md");
            TextFiles.write(c, TextFiles.read(c).replace("- Decision: noted.", "- Decision: noted, by hand."));
        });
        t.ok("state", "accept-edit", "clarifications.md", "--reason", "a typo");
        assertThat(t.actions.acceptEdit(F, "clarifications.md", "a typo").document()).isEqualTo("clarifications.md");
        t.same("state accept-edit");
    }

    @Test
    void prRecordAndPrMergedRecordWhatTheirCommandsRecord() throws Exception {
        Twin t = new Twin("pr");
        t.both(env -> {
            env.start();
            Path remote = env.outside.resolve("origin.git");
            new Git(env.outside).run("init", "-q", "--bare", remote.toString());
            env.git.run("remote", "add", "origin", remote.toString());
            TextFiles.write(env.featureDir().resolve("plan.md"), BuildFakes.plan(false));
            TextFiles.write(env.featureDir().resolve("clarifications.md"), BuildFakes.CLARIFICATIONS);
            env.engine.store().update(F, s -> {
                s.stage = 7;
                s.documents.pendingAgents.add("aisdlc:griller");
                s.documents.pendingAgents.add("aisdlc:planner");
            });
            StepEngine steps = new StepEngine(env.engine, StepRegistry.standard(env.engine).withCheckRunner(new BuildFakes.Checks()));
            assertThat(steps.step(F, "cli", false).human.action).isEqualTo("open-pr");
        });
        t.same("the plan PR is prepared the same");
        t.ok("pr", "record", "101");
        assertThat(t.actions.prRecord(F, 101, null, false).number).isEqualTo(101);
        t.same("pr record");
        t.ok("pr", "merged", "101", "--outcome", "as-is");
        FeatureState.Pr pr = t.actions.prMerged(F, 101, "as-is");
        assertThat(pr.outcome).isEqualTo("as-is");
        assertThat(pr.merged.by).isEqualTo("developer");
        t.same("pr merged");
    }

    // ---- the twins ----

    /** What sets up a repo, the same way in both twins. */
    interface Setup {
        void on(TestEnv env) throws Exception;
    }

    /** Two repos set up the same way: the CLI's commands run in one, {@link HumanActions} in the other. */
    final class Twin {
        final Path cliBase;
        final Path uiBase;
        final TestEnv cli;
        final TestEnv ui;
        final FakeMaven cliMaven;
        final FakeMaven uiMaven;
        final HumanActions actions;
        String out;
        String err;

        Twin(String name) throws IOException {
            cliBase = tmp.resolve(name + "-cli");
            uiBase = tmp.resolve(name + "-ui");
            cli = new TestEnv(cliBase, true);
            ui = new TestEnv(uiBase, true);
            cliMaven = new FakeMaven(cli.root);
            uiMaven = new FakeMaven(ui.root);
            actions = new HumanActions(StepRegistry.standard(ui.engine), uiMaven);
        }

        void both(Setup s) throws Exception {
            s.on(cli);
            s.on(ui);
        }

        /** Runs a command in the CLI's twin as the jar runs it; returns its exit code. */
        int cmd(String... args) {
            List<String> all = new ArrayList<>(List.of(args));
            all.add("--repo");
            all.add(cli.root.toString());
            StringWriter o = new StringWriter();
            StringWriter e = new StringWriter();
            CommandLine cl = new CommandLine(new Root());
            cl.addSubcommand(new CommandLine(new StateCommand()));
            cl.addSubcommand(new CommandLine(new ModeCommand()));
            cl.addSubcommand(new CommandLine(new StepCommand()));
            cl.addSubcommand(new CommandLine(new QuestionsCommand()));
            cl.addSubcommand(new CommandLine(new PrecheckCommand(cliMaven, Clock.system(), Config::load)));
            cl.addSubcommand(new CommandLine(new TaskCommand()));
            cl.addSubcommand(new CommandLine(new PlanCommand()));
            cl.addSubcommand(new CommandLine(new PrCommand()));
            cl.addSubcommand(new CommandLine(new aisdlc.engine.cli.IngestCommand()));
            cl.addSubcommand(new CommandLine(new ContractCommand()));
            cl.setOut(new PrintWriter(o));
            cl.setErr(new PrintWriter(e));
            cl.setExecutionExceptionHandler((ex, c, r) -> {
                e.write(String.valueOf(ex.getMessage()));
                return ex instanceof aisdlc.core.AisdlcException a ? a.exitCode() : 4;
            });
            int code = cl.execute(all.toArray(new String[0]));
            out = o.toString();
            err = e.toString();
            return code;
        }

        void ok(String... args) {
            assertThat(cmd(args)).as(String.join(" ", args) + ": " + out + err).isZero();
        }

        void same(String what) throws IOException {
            Map<String, String> a = snapshot(cli, cliBase);
            Map<String, String> b = snapshot(ui, uiBase);
            assertThat(b.keySet()).as(what + ": the files").containsExactlyElementsOf(a.keySet());
            for (String k : a.keySet()) {
                assertThat(b.get(k)).as(what + ": " + k).isEqualTo(a.get(k));
            }
        }
    }

    @Command(name = "aisdlc")
    static class Root {
    }

    /**
     * What the jar left in a repo: the text files under {@code .aisdlc/local} (not briefs, logs, locks or hashes) and
     * {@code docs/aisdlc}, and git's branches, log and status; masked.
     */
    static Map<String, String> snapshot(TestEnv env, Path base) throws IOException {
        Map<String, String> m = new TreeMap<>();
        for (Path dir : List.of(env.root.resolve(".aisdlc/local"), env.root.resolve("docs/aisdlc"))) {
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (Stream<Path> s = Files.walk(dir)) {
                for (Path p : s.filter(Files::isRegularFile).sorted().toList()) {
                    String rel = env.root.relativize(p).toString().replace('\\', '/');
                    if (rel.startsWith(".aisdlc/local/briefs/") || rel.startsWith(".aisdlc/local/logs/")
                            || !rel.matches(".*\\.(json|jsonl|md|yaml|yml|txt)$")) {
                        continue;
                    }
                    m.put(rel, mask(TextFiles.read(p), base));
                }
            }
        }
        m.put("git: branches", env.git.run("branch", "--format=%(refname:short)").out());
        m.put("git: current branch", env.git.currentBranch());
        m.put("git: log", mask(env.git.run("log", "--branches", "--format=%s%n%b%n--").out(), base));
        m.put("git: status", env.git.run("status", "--porcelain").out());
        return m;
    }

    /** The text with the twin's own paths, times, hashes, random IDs and durations masked. */
    static String mask(String text, Path base) {
        String t = text;
        String b = base.toAbsolutePath().normalize().toString();
        for (String form : List.of(b.replace("\\", "\\\\"), b, b.replace('\\', '/'))) {
            t = t.replace(form, "<base>");
        }
        t = t.replaceAll("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?Z", "<time>");
        t = t.replaceAll("\\b[0-9a-f]{64}\\b", "<sha256>");
        t = t.replaceAll("\\b[0-9a-f]{40}\\b", "<sha>");
        t = t.replaceAll("\\b[SR]-[0-9a-f]{12}\\b", "<id>");
        t = t.replaceAll("briefs/[0-9a-f]{16}", "briefs/<brief>");
        t = t.replaceAll("\"durationMs\": \\d+", "\"durationMs\": <n>");
        return t;
    }
}
