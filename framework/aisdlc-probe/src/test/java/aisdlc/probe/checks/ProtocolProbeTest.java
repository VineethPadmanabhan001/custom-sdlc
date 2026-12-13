package aisdlc.probe.checks;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.install.ProtocolPing;
import aisdlc.probe.Fx;
import aisdlc.probe.Outcome;
import aisdlc.probe.Status;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Check 1: the raw ping decides {@code ui.sdk}. */
class ProtocolProbeTest {

    private static Outcome run(Fx fx) {
        return new ProtocolProbe().run(fx.ctx());
    }

    @Test
    void protocol3PicksTheLegacySdk(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.ping = l -> ProtocolPing.Result.ok(3);

        Outcome o = run(fx);

        assertThat(o.status()).isEqualTo(Status.PASS);
        assertThat(o.settings()).containsExactly(java.util.Map.entry("ui.sdk", "legacy"));
        assertThat(o.evidence()).contains("protocol 3").contains("legacy SDK").contains("sign-in, proxy or custom CA");
    }

    @Test
    void protocol4PicksTheCurrentSdk(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.ping = l -> ProtocolPing.Result.ok(4);

        Outcome o = run(fx);

        assertThat(o.status()).isEqualTo(Status.PASS);
        assertThat(o.settings()).containsExactly(java.util.Map.entry("ui.sdk", "current"));
    }

    @Test
    void aProtocolOutsideBothRangesFailsAndSetsNothing(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.ping = l -> ProtocolPing.Result.ok(5);

        Outcome o = run(fx);

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.settings()).isEmpty();
        assertThat(o.evidence()).contains("protocol 5").contains("ui.runtime.source: mirror");
    }

    @Test
    void aPingWithNoAnswerFails(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.ping = l -> ProtocolPing.Result.failed("no answer to ping within 30 seconds");

        Outcome o = run(fx);

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.settings()).isEmpty();
        assertThat(o.evidence()).contains("no answer to ping");
    }

    @Test
    void theCliIsPingedWithItsOwnLaunchCommand(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.copilot = List.of("cmd.exe", "/c", "copilot.cmd");
        List<List<String>> seen = new java.util.ArrayList<>();
        fx.ping = l -> {
            seen.add(l);
            return ProtocolPing.Result.ok(3);
        };

        run(fx);

        assertThat(seen).containsExactly(List.of("cmd.exe", "/c", "copilot.cmd"));
    }

    @Test
    void withoutACliItFails(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.copilot = null;

        assertThat(run(fx).status()).isEqualTo(Status.FAIL);
    }

    @Test
    void withoutCompatibilityYamlItUsesTheSpecRangesAndSaysSo(@TempDir Path tmp) throws Exception {
        Fx fx = new Fx(tmp);
        Files.delete(fx.platform.resolve("compatibility.yaml"));

        Outcome o = run(fx);

        assertThat(o.settings()).containsEntry("ui.sdk", "legacy");
        assertThat(o.evidence()).contains("no compatibility.yaml found");
    }
}
