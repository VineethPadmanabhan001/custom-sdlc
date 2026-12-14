package aisdlc.vcs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.ProcessRunner;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GitRemoteTest {

    @TempDir
    Path tmp;

    @Test
    void onlyFeatureBranchesArePushedToTheBareRemote() throws Exception {
        Fixture f = Fixture.of(tmp, 0);
        f.git.createAndCheckout("topic", "main");
        f.commit("x.txt", "x\n", "x");
        f.git.createAndCheckout("aisdlc/other-feature/p1", "main");

        assertThat(f.remoteHas(Fixture.PLAN)).isTrue();
        for (String b : List.of("topic", "main", "aisdlc/other-feature/p1", "aisdlc/order-status", "aisdlc/order-status/",
                "aisdlc/order-status/../x", "aisdlc/order-status/p1:main", "--delete", "")) {
            assertThatThrownBy(() -> f.remote.push(b)).as(b).isInstanceOfSatisfying(AisdlcException.class,
                    e -> assertThat(e.exitCode()).isEqualTo(3));
        }
        assertThat(f.remoteHas("topic")).isFalse();
        assertThat(f.remoteHas("aisdlc/other-feature/p1")).isFalse();
        assertThatThrownBy(() -> f.remote.pushForceWithLease("topic", "abc")).isInstanceOf(AisdlcException.class);
    }

    @Test
    void aFeatureBranchIsPushedAndTracked() throws Exception {
        Fixture f = Fixture.of(tmp, 0);
        f.phase(1, "First");
        assertThat(f.remoteHas(f.branch(1))).isTrue();
        assertThat(f.remoteTip(f.branch(1))).isEqualTo(f.tip(f.branch(1)));
        assertThat(f.cli.trackingTip("origin", f.branch(1))).contains(f.tip(f.branch(1)));
    }

    @Test
    void theRemoteMustBeAPlainRemoteNameNotAUrlOrAPath() {
        // Review finding A3: branches.remote comes from config an agent could edit; a URL or path would push anywhere.
        List<ProcessRunner.Request> seen = new ArrayList<>();
        ProcessRunner fake = r -> {
            seen.add(r);
            return ProcessRunner.Result.success("");
        };
        for (String bad : List.of("https://evil.example/repo.git", "git@evil.example:x/y.git", "C:\\temp\\bare", "/tmp/bare",
                "../bare", ".", "..", "-q", "--receive-pack=calc", "ext::sh -c calc", "file:///tmp/x", "origin/x", "a b", "")) {
            assertThatThrownBy(() -> new GitRemote(new GitCli(tmp, fake), bad, "aisdlc", "order-status")).as(bad)
                    .isInstanceOfSatisfying(AisdlcException.class, e -> {
                        assertThat(e.exitCode()).isEqualTo(2);
                        assertThat(e.getMessage()).contains("branches.remote");
                    });
        }
        assertThat(seen).isEmpty();
        for (String good : List.of("origin", "upstream", "ado-main", "team_1", "my.remote")) {
            assertThat(new GitRemote(new GitCli(tmp, fake), good, "aisdlc", "order-status").remoteName()).isEqualTo(good);
        }
    }

    @Test
    void aFailedPushCarriesGitsMessage() throws Exception {
        Fixture f = Fixture.of(tmp, 0);
        GitRemote broken = new GitRemote(new GitCli(f.root, ProcessRunner.system()), "nowhere", "aisdlc", Fixture.FEATURE);
        assertThatThrownBy(() -> broken.push(Fixture.PLAN)).isInstanceOf(PushFailedException.class)
                .hasMessageContaining("failed");
    }

    @Test
    void commandLinesTimeoutAndEnvironment() {
        List<ProcessRunner.Request> seen = new ArrayList<>();
        ProcessRunner fake = r -> {
            seen.add(r);
            return ProcessRunner.Result.success("");
        };
        GitRemote r = new GitRemote(new GitCli(tmp, fake), "origin", "aisdlc", "order-status");
        r.push("aisdlc/order-status/p1");
        r.pushForceWithLease("aisdlc/order-status/p2", "abc123");
        r.pushForceWithLease("aisdlc/order-status/p3", null);
        r.fetch("main");
        assertThat(seen.get(0).command()).containsExactly("git", "push", "-u", "origin", "aisdlc/order-status/p1");
        assertThat(seen.get(1).command()).containsExactly("git", "push",
                "--force-with-lease=aisdlc/order-status/p2:abc123", "origin", "aisdlc/order-status/p2");
        assertThat(seen.get(2).command()).contains("--force-with-lease=aisdlc/order-status/p3:");
        assertThat(seen.get(3).command()).containsExactly("git", "fetch", "-q", "origin",
                "+refs/heads/main:refs/remotes/origin/main");
        for (ProcessRunner.Request q : seen) {
            assertThat(q.env()).containsEntry("GIT_TERMINAL_PROMPT", "0");
            assertThat(q.timeout()).isEqualTo(Duration.ofMinutes(5));
            assertThat(q.command()).doesNotContain("--force", "-f");
        }
    }

    @Test
    void aRefusedForcePushIsReportedAsAStaleLease() {
        ProcessRunner fake = r -> ProcessRunner.Result.of(1, "", "! [rejected] p2 -> p2 (stale info)");
        GitRemote r = new GitRemote(new GitCli(tmp, fake), "origin", "aisdlc", "order-status");
        assertThatThrownBy(() -> r.pushForceWithLease("aisdlc/order-status/p2", "abc"))
                .isInstanceOfSatisfying(PushFailedException.class, e -> assertThat(e.staleLease()).isTrue());
    }

    @Test
    void aTimedOutPushSaysSo() {
        ProcessRunner fake = r -> ProcessRunner.Result.timeout("");
        GitRemote r = new GitRemote(new GitCli(tmp, fake), "origin", "aisdlc", "order-status");
        assertThatThrownBy(() -> r.push("aisdlc/order-status/p1")).isInstanceOf(PushFailedException.class)
                .hasMessageContaining("5 minutes");
    }
}
