package aisdlc.vcs.cli;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.AisdlcException;
import aisdlc.core.Clock;
import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.StateStore;
import aisdlc.vcs.Branches;
import aisdlc.vcs.GitCli;
import aisdlc.vcs.GitRemote;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

/** The commands, run through picocli against a repo with a local bare remote. */
class VcsCommandsTest {

    private static final String FEATURE = "order-status";
    private static final String PLAN = "aisdlc/order-status/plan";

    @TempDir
    Path tmp;

    Path root;
    Path bare;
    Git git;
    StateStore store;

    @BeforeEach
    void setUp() throws Exception {
        bare = tmp.resolve("remote.git");
        Files.createDirectories(bare);
        new Git(bare).run("init", "--bare", "-q");
        root = tmp.resolve("work");
        git = Git.init(root);
        git.addExclude(".aisdlc/local/");
        git.run("remote", "add", "origin", bare.toString());
        Files.writeString(root.resolve("README.md"), "hi\n");
        git.add("README.md");
        git.commit("first");
        store = new StateStore(root, Clock.system());
        FeatureState s = FeatureState.create(FEATURE, "full", Clock.system());
        s.branches.put("plan", PLAN);
        store.create(s);
        git.createAndCheckout(PLAN, "main");
        GitRemote remote = new GitRemote(new GitCli(root, aisdlc.core.ProcessRunner.system()), "origin", "aisdlc", FEATURE);
        remote.push(PLAN);
        Branches.createPhaseBranch(git, store, "aisdlc", FEATURE, 1, "First");
        Files.writeString(root.resolve("a.txt"), "a\n");
        git.add("a.txt");
        git.commit("P1: a");
        remote.push("aisdlc/order-status/p1");
        store.update(FEATURE, st -> {
            FeatureState.Pr p = new FeatureState.Pr();
            p.kind = "phase";
            p.phase = "P1";
            p.branch = "aisdlc/order-status/p1";
            p.target = PLAN;
            st.prs.add(p);
        });
    }

    private record Outcome(int exit, String out) {
    }

    private Outcome run(String... args) {
        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw);
        CommandLine cmd = new CommandLine(new TopForTest());
        cmd.setOut(pw);
        cmd.setErr(pw);
        cmd.setExecutionExceptionHandler((ex, c, r) -> {
            pw.println(ex.getMessage());
            pw.flush();
            return ex instanceof AisdlcException a ? a.exitCode() : ex instanceof CommandLine.ParameterException ? 2 : 4;
        });
        String[] full = new String[args.length + 2];
        System.arraycopy(args, 0, full, 0, args.length);
        full[args.length] = "--repo";
        full[args.length + 1] = root.toString();
        int code = cmd.execute(full);
        pw.flush();
        return new Outcome(code, sw.toString());
    }

    @CommandLine.Command(name = "aisdlc", subcommands = {PrCommand.class, RestackCommand.class})
    static class TopForTest implements Runnable {
        @Override
        public void run() {
        }
    }

    @Test
    void recordMergedStatusAndRetargetRoundTrip() {
        assertThat(run("pr", "record", "101", "--branch", "aisdlc/order-status/p1").exit()).isZero();
        assertThat(store.read(FEATURE).prs.get(0).number).isEqualTo(101);

        Outcome status = run("pr", "status", "--no-fetch", "--feature", FEATURE);
        assertThat(status.exit()).isZero();
        assertThat(status.out()).contains("#101").contains(PLAN).contains("open");

        Outcome json = run("pr", "status", "--no-fetch", "--json");
        assertThat(json.out()).contains("\"number\": 101").contains("\"state\": \"open\"");

        assertThat(run("pr", "retarget").out()).contains("Nothing to retarget");

        Outcome merged = run("pr", "merged", "101", "--outcome", "minor");
        assertThat(merged.exit()).isZero();
        assertThat(merged.out()).contains("merged").contains("minor");
        FeatureState.Pr pr = store.read(FEATURE).prs.get(0);
        assertThat(pr.merged.by).isEqualTo("developer");
        assertThat(pr.outcome).isEqualTo("minor");
    }

    @Test
    void usageAndRefusalsGiveExitCodes() {
        assertThat(run("pr").exit()).isEqualTo(2);
        assertThat(run("pr", "merged", "101", "--outcome", "great").exit()).isEqualTo(2);
        assertThat(run("pr", "record", "5", "--branch", "aisdlc/order-status/p9").exit()).isEqualTo(3);
        assertThat(run("pr", "status", "--feature", "other-feature").exit()).isEqualTo(2);
    }

    @Test
    void restackReportsWhenThereIsNothingToDo() {
        Outcome o = run("restack");
        assertThat(o.exit()).isZero();
        assertThat(o.out()).contains("Nothing to restack");
        assertThat(run("restack", "--json").out()).contains("\"moved\"");
    }
}
