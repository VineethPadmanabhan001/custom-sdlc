package aisdlc.probe.checks;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.TextFiles;
import aisdlc.probe.Fx;
import aisdlc.probe.Jsonl;
import aisdlc.probe.Outcome;
import aisdlc.probe.Status;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Check 18: fixture session folders under {@code session-state}. */
class SessionLogProbeTest {

    private static Path sessions(Fx fx) {
        return fx.profile.resolve(".copilot").resolve("session-state");
    }

    private static void session(Fx fx, String id, String events, long ageMinutes) throws IOException {
        Path dir = sessions(fx).resolve(id);
        TextFiles.write(dir.resolve("workspace.yaml"), "id: " + id + "\ncwd: " + fx.work + "\n");
        if (events != null) {
            Path f = dir.resolve("events.jsonl");
            TextFiles.write(f, events);
            Files.setLastModifiedTime(f, FileTime.fromMillis(System.currentTimeMillis() - ageMinutes * 60_000));
        }
    }

    private static final String WITH_SUBAGENT = new Jsonl().sub("c1", "aisdlc-probe:model-probe", "m").text()
            + "{\"type\":\"tool.execution_start\",\"data\":{\"toolCallId\":\"t1\",\"parentToolCallId\":\"c1\"}}\n";
    private static final String NO_SUBAGENT = "{\"type\":\"user.message\",\"data\":{\"content\":\"hi\",\"parentToolCallId\":null}}\n";

    @Test
    void anEventLogWithSubagentLinesPicksTheSessionLog(@TempDir Path tmp) throws Exception {
        Fx fx = new Fx(tmp);
        session(fx, "s-old", NO_SUBAGENT, 60);
        session(fx, "s-new", WITH_SUBAGENT, 1);

        Outcome o = new SessionLogProbe().run(fx.ctx());

        assertThat(o.status()).isEqualTo(Status.PASS);
        assertThat(o.settings()).containsExactly(java.util.Map.entry("watch.source", "session-log"));
        assertThat(o.evidence()).contains("2 newest session folders: 2 with an events.jsonl, 1 with subagent.started lines, 1 with parentToolCallId");
    }

    @Test
    void sessionsWithNoEventLogPickTheHookFeed(@TempDir Path tmp) throws Exception {
        Fx fx = new Fx(tmp);
        session(fx, "s1", null, 1);
        session(fx, "s2", null, 2);

        Outcome o = new SessionLogProbe().run(fx.ctx());

        assertThat(o.status()).isEqualTo(Status.PASS);
        assertThat(o.settings()).containsExactly(java.util.Map.entry("watch.source", "hooks"));
        assertThat(o.evidence()).contains("keeps no event log here");
    }

    @Test
    void anEventLogBeforeAnySubagentSetsNothingAndSaysWhatToDo(@TempDir Path tmp) throws Exception {
        Fx fx = new Fx(tmp);
        session(fx, "s1", NO_SUBAGENT, 1);

        Outcome o = new SessionLogProbe().run(fx.ctx());

        assertThat(o.status()).isEqualTo(Status.PASS);
        assertThat(o.settings()).isEmpty();
        assertThat(o.evidence()).contains("no session shows a subagent yet").contains("left at auto");
    }

    @Test
    void aNullParentIsNotAParent(@TempDir Path tmp) throws Exception {
        Fx fx = new Fx(tmp);
        session(fx, "s1", new Jsonl().sub("c1", "a:b", "m").text() + NO_SUBAGENT, 1);

        Outcome o = new SessionLogProbe().run(fx.ctx());

        assertThat(o.settings()).isEmpty();
        assertThat(o.evidence()).contains("1 with subagent.started lines, 0 with parentToolCallId");
    }

    @Test
    void noSessionFolderMeansNotCheckedNotFailed(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);

        Outcome o = new SessionLogProbe().run(fx.ctx());

        assertThat(o.status()).isEqualTo(Status.SKIPPED);
        assertThat(o.settings()).isEmpty();
        assertThat(o.evidence()).contains("no session has run yet").contains("run this probe again");
    }

    @Test
    void anEmptySessionStateFolderMeansNotChecked(@TempDir Path tmp) throws Exception {
        Fx fx = new Fx(tmp);
        Files.createDirectories(sessions(fx));

        assertThat(new SessionLogProbe().run(fx.ctx()).status()).isEqualTo(Status.SKIPPED);
    }

    @Test
    void onlyTheNewestFoldersAreLookedAt(@TempDir Path tmp) throws Exception {
        Fx fx = new Fx(tmp);
        session(fx, "s-ancient", WITH_SUBAGENT, 10_000);
        for (int i = 0; i < 8; i++) {
            session(fx, "s" + i, NO_SUBAGENT, i);
        }

        Outcome o = new SessionLogProbe().run(fx.ctx());

        assertThat(o.evidence()).contains("8 newest session folders").contains("0 with subagent.started lines");
    }

    @Test
    void theEventLogIsOnlyReadNeverCopied(@TempDir Path tmp) throws Exception {
        Fx fx = new Fx(tmp);
        session(fx, "s1", WITH_SUBAGENT, 1);
        var ctx = fx.ctx();

        new SessionLogProbe().run(ctx);

        assertThat(Fx.files(ctx.runDir())).isEmpty();
    }
}
