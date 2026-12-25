package aisdlc.engine;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * D-089 (the user, 2026-12-26: no hanging files on the machine at the end of a session): the cleanup removes scratch
 * files only. At the end of a work session a feature in progress keeps what it may still need; a finished feature loses
 * all its scratch files, and its last step offers the cleanup. The record always stays.
 */
class CleanupTest {

    static final String F = TestEnv.FEATURE;

    @TempDir
    Path tmp;

    TestEnv env;
    Path local;
    Path copilot;

    @BeforeEach
    void setUp() throws IOException {
        env = new TestEnv(tmp.resolve("home"));
        copilot = tmp.resolve("copilot-home");
        // never the developer's own Copilot folder
        env.config("watch:\n  copilotHome: " + copilot.toString().replace('\\', '/') + "\n");
        env.start();
        local = env.root.resolve(".aisdlc/local");
    }

    private Path file(Path p, String text, String at) throws IOException {
        TextFiles.write(p, text);
        Files.setLastModifiedTime(p, FileTime.from(Instant.parse(at)));
        return p;
    }

    /** The scratch files of a feature, and the record next to them. */
    private void scratch() throws IOException {
        file(local.resolve("logs/" + F + "/PC-0001.log"), "old build output\n", "2026-12-10T10:00:00Z");
        file(local.resolve("logs/" + F + "/PC-0002.log"), "newest build output\n", "2026-12-11T10:00:00Z");
        file(local.resolve("prechecks/" + F + "/PC-0001.json"), "{}\n", "2026-12-10T10:00:00Z");
        file(local.resolve("briefs/0123456789abcdef.md"), "# a brief\n", "2026-12-10T10:00:00Z");
        file(local.resolve("pr-" + F + "-plan.md"), "the plan PR's text\n", "2026-12-10T10:00:00Z");
        file(local.resolve("conflicts/" + F + "-ABC.patch"), "diff\n", "2026-12-10T10:00:00Z");
        file(env.featureDir().resolve("choice-0000000000000001.txt"), "a reason\n", "2026-12-10T10:00:00Z");
    }

    @Test
    void theEndOfASessionKeepsWhatAFeatureInProgressStillNeeds() throws IOException {
        scratch();
        file(local.resolve("conflict-message-1.txt"), "message\n", "2020-01-01T00:00:00Z");
        file(local.resolve("commit-message.txt"), "left by a crash\n", "2020-01-01T00:00:00Z");

        Cleanup.Plan plan = new Cleanup(env.engine).planAll();
        assertThat(plan.items()).extracting(i -> i.path().getFileName().toString()).containsExactlyInAnyOrder(
                "PC-0001.log", "choice-0000000000000001.txt", "conflict-message-1.txt", "commit-message.txt");
        assertThat(plan.text()).contains("1 build log").contains("Kept: each feature's record");

        Cleanup.Result r = new Cleanup(env.engine).run(plan);
        assertThat(r.files()).isEqualTo(4);
        assertThat(local.resolve("logs/" + F + "/PC-0002.log")).as("the newest log").exists();
        assertThat(local.resolve("logs/" + F + "/PC-0001.log")).doesNotExist();
        assertThat(local.resolve("prechecks/" + F + "/PC-0001.json")).as("the record").exists();
        assertThat(local.resolve("briefs/0123456789abcdef.md")).as("the record").exists();
        assertThat(local.resolve("pr-" + F + "-plan.md")).as("until the feature is finished").exists();
        assertThat(local.resolve("conflicts/" + F + "-ABC.patch")).as("until the feature is finished").exists();
        assertThat(env.state().history).anyMatch(h -> Cleanup.EVENT.equals(h.event) && Boolean.FALSE.equals(h.detail.get("finished")));
    }

    @Test
    void aFeatureWithAnOpenStepIsSkipped() throws IOException {
        scratch();
        env.engine.store().update(F, s -> {
            s.openStep = new FeatureState.OpenStep();
            s.openStep.id = "0000000000000001";
        });
        Cleanup.Plan plan = new Cleanup(env.engine).planAll();
        assertThat(plan.items()).isEmpty();
        assertThat(plan.text()).contains(F + ": skipped, a step is open");
    }

    @Test
    void aFinishedFeatureOffersTheCleanupAsItsLastStepAndLosesAllItsScratchFiles() throws IOException {
        scratch();
        Path session = copilot.resolve("session-state/7f1c2a9e-0d3b-4c55-9a77-1b2c3d4e5f60");
        file(session.resolve("events.jsonl"), "{}\n", "2026-12-10T10:00:00Z");
        Path otherSession = copilot.resolve("session-state/not-this-feature");
        file(otherSession.resolve("events.jsonl"), "{}\n", "2026-12-10T10:00:00Z");
        env.engine.store().update(F, s -> {
            FeatureState.Pr pr = new FeatureState.Pr();
            pr.kind = "plan";
            pr.branch = "aisdlc/" + F + "/plan";
            pr.number = 101;
            s.prs.add(pr);
            s.stage = Stages.COMPLETE;
            s.completedAt = env.clock.iso();
            s.record(env.clock, "step.session", AttemptLoop.detail("id", "0000000000000002", "sdkSessionId",
                    "7f1c2a9e-0d3b-4c55-9a77-1b2c3d4e5f60"));
        });
        Answer open = env.steps.step(F, "cli", false);
        assertThat(open.kind).as("a PR is still open").isEqualTo("done");
        assertThat(open.message).contains("the last step cleans up");

        env.engine.store().update(F, s -> {
            s.prs.get(0).merged = new FeatureState.Merged();
            s.prs.get(0).merged.at = env.clock.iso();
        });
        assertThat(Cleanup.finished(env.state())).isTrue();
        Answer last = env.steps.step(F, "cli", false);
        assertThat(last.kind).isEqualTo("human");
        assertThat(last.human.action).isEqualTo(Cleanup.ACTION);
        assertThat(last.human.command).isEqualTo("aisdlc cleanup " + F);
        assertThat(last.message).contains("The feature is finished").contains("2 build logs").contains("1 PR text draft")
                .contains("1 Copilot log of a web UI run");

        Cleanup.Result r = new HumanActions(env.engine).cleanup(F);
        assertThat(r.files()).isEqualTo(6);
        assertThat(local.resolve("logs/" + F)).as("the empty folder too").doesNotExist();
        assertThat(local.resolve("pr-" + F + "-plan.md")).doesNotExist();
        assertThat(local.resolve("conflicts")).doesNotExist();
        assertThat(session).doesNotExist();
        assertThat(otherSession).as("another session").exists();
        assertThat(local.resolve("prechecks/" + F + "/PC-0001.json")).exists();
        assertThat(local.resolve("briefs/0123456789abcdef.md")).exists();
        assertThat(env.engine.store().exists(F)).as("the state stays").isTrue();
        assertThat(env.state().history).anyMatch(h -> Cleanup.EVENT.equals(h.event) && Boolean.TRUE.equals(h.detail.get("finished")));

        Answer after = env.steps.step(F, "cli", false);
        assertThat(after.kind).isEqualTo("done");
        assertThat(after.message).contains("Its scratch files are cleaned up");
        assertThat(new Cleanup(env.engine).plan(F).text()).contains("Nothing to clean up");
    }

    @Test
    void sizesReadPlainly() {
        assertThat(Cleanup.size(512)).isEqualTo("512 B");
        assertThat(Cleanup.size(3482)).isEqualTo("3.4 KB");
        assertThat(Cleanup.size(12L * 1024 * 1024)).isEqualTo("12.0 MB");
    }
}
