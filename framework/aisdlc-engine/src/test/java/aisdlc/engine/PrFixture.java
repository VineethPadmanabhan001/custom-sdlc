package aisdlc.engine;

import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.TextFiles;
import aisdlc.vcs.Branches;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import picocli.CommandLine;
import picocli.CommandLine.Command;

/**
 * What the PR-stage and fix-path tests share: a started feature with a bare {@code origin}, the two-phase plan of
 * {@link BuildFakes}, a fake precheck, and the commands of the PR steps run as the jar runs them.
 */
public final class PrFixture {

    public static final String PLAN_BRANCH = BuildFakes.PLAN_BRANCH;
    public static final String P1 = BuildFakes.P1;
    public static final String P2 = BuildFakes.P2;

    /** The commands these tests run. */
    @Command(name = "aisdlc", subcommands = {aisdlc.vcs.cli.PrCommand.class, aisdlc.vcs.cli.RestackCommand.class,
        aisdlc.engine.cli.FixCommand.class, aisdlc.engine.cli.CommitCommand.class, aisdlc.engine.cli.CheckCommand.class,
        aisdlc.report.cli.ReportCommand.class})
    public static class Root {
    }

    public final TestEnv env;
    public final Path remote;
    public final BuildFakes.Checks checks = new BuildFakes.Checks();
    public final StepEngine steps;
    public String out;
    public String err;

    public PrFixture(Path tmp) throws IOException {
        env = new TestEnv(tmp);
        env.start();
        remote = tmp.resolve("origin.git");
        new Git(tmp).run("init", "-q", "--bare", remote.toString());
        env.git.run("remote", "add", "origin", remote.toString());
        steps = new StepEngine(env.engine, StepRegistry.standard(env.engine).withCheckRunner(checks));
        System.setProperty("AISDLC_HOME", env.platformHome.toString());
    }

    public void close() {
        System.clearProperty("AISDLC_HOME");
    }

    public Answer step() {
        return steps.step(TestEnv.FEATURE, "cli", false);
    }

    public Answer after(Answer a) {
        return steps.after(TestEnv.FEATURE, a.id, a.token, null, false);
    }

    public FeatureState state() {
        return env.state();
    }

    /** The plan and the clarifications written by the agents and not committed yet: the feature at stage 7. */
    public void atStage7() {
        TextFiles.write(env.featureDir().resolve("plan.md"), BuildFakes.plan(false));
        TextFiles.write(env.featureDir().resolve("clarifications.md"), BuildFakes.CLARIFICATIONS);
        env.engine.store().update(TestEnv.FEATURE, s -> {
            s.stage = 7;
            s.documents.pendingAgents.add("aisdlc:griller");
            s.documents.pendingAgents.add("aisdlc:planner");
            // the agent steps that wrote them, as the history has them
            s.record(env.clock, "step.issued", AttemptLoop.detail("id", "S-griller", "kind", "agent", "stage", 5,
                    "agent", "aisdlc:griller"));
            s.record(env.clock, "step.issued", AttemptLoop.detail("id", "S-planner", "kind", "agent", "stage", 6,
                    "agent", "aisdlc:planner"));
        });
    }

    /**
     * The plan PR recorded as {@code #101}; the branch of phase {@code n} made, with one code commit of its own; the
     * feature at stage 10 of that phase.
     */
    public void phaseBuilt(int n) {
        if (n == 1) {
            atStage7();
            env.git.run("add", "-A", "--", "docs");
            env.git.commit("order-status: documents");
            env.git.run("push", "-q", "-u", "origin", PLAN_BRANCH);
            String head = env.git.headCommit();
            env.engine.store().update(TestEnv.FEATURE, s -> {
                FeatureState.Pr pr = new FeatureState.Pr();
                pr.kind = "plan";
                pr.branch = PLAN_BRANCH;
                pr.target = "main";
                pr.preparedAt = env.clock.iso();
                pr.headCommit = head;
                pr.number = 101;
                pr.recordedAt = env.clock.iso();
                s.prs.add(pr);
                s.documents.pendingAgents.clear();
            });
        }
        Branches.createPhaseBranch(env.git, env.engine.store(), "aisdlc", TestEnv.FEATURE, n, n == 1
                ? "Contract tests and the order lookup" : "Search");
        String file = n == 1 ? BuildFakes.STATUS : BuildFakes.SEARCH;
        TextFiles.write(env.root.resolve(file), "class Code" + n + " { }\n");
        env.git.add(file);
        env.git.commit("P" + n + "-T1: code of phase " + n);
        env.engine.store().update(TestEnv.FEATURE, s -> {
            s.stage = 10;
            s.phase = n;
            if (s.phaseById("P2") == null) {
                FeatureState.Phase p = new FeatureState.Phase();
                p.id = "P2";
                p.title = "Search";
                s.phases.add(p);
            }
        });
    }

    /** The tip of a branch in the bare remote, or null when it is not there. */
    public String remoteTip(String branch) {
        Git.Result r = new Git(remote).exec("rev-parse", "--verify", "-q", "refs/heads/" + branch);
        return r.exitCode() == 0 ? r.out().trim() : null;
    }

    public String tip(String branch) {
        return env.git.run("rev-parse", branch).out().trim();
    }

    /** Runs a command as the jar runs it; returns its exit code and keeps its output. */
    public int cmd(String... args) {
        List<String> all = new ArrayList<>(List.of(args));
        all.add("--repo");
        all.add(env.root.toString());
        StringWriter o = new StringWriter();
        StringWriter e = new StringWriter();
        CommandLine cl = new CommandLine(new Root());
        cl.getSubcommands().get("pr").addSubcommand(new aisdlc.engine.cli.PrOpenCommand());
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

    /** The subjects of the commits on HEAD that are not on {@code base}, oldest first. */
    public List<String> subjects(String base) {
        return BuildFakes.subjects(env, base);
    }

    public String message(String rev) {
        return BuildFakes.message(env, rev);
    }

    public List<String> files(String rev) {
        return BuildFakes.files(env, rev);
    }
}
