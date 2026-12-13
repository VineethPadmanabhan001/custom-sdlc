package aisdlc.probe.checks;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.ProcessRunner;
import aisdlc.probe.Fx;
import aisdlc.probe.Outcome;
import aisdlc.probe.ProbeContext;
import aisdlc.probe.Status;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Check 2: one {@code -p} run per model; an accepted Opus ID can set the strong tier. */
class ModelIdsProbeTest {

    private static final String REFUSAL = "Error: Model \"claude-opus-5.5\" from --model flag is not available."
            + " Available models: claude-sonnet-5.5, claude-sonnet-5, claude-haiku-5.5, claude-opus-5";

    @Test
    void anAcceptedOpusIdSetsTheStrongTier(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        ProbeContext ctx = fx.ctx();

        Outcome o = new ModelIdsProbe().run(ctx);

        assertThat(o.status()).isEqualTo(Status.PASS);
        assertThat(o.settings()).containsExactly(java.util.Map.entry("models.tiers.strong", "claude-opus-5.5"));
        assertThat(o.evidence()).contains("accepted: claude-sonnet-5.5, claude-opus-5.5, claude-haiku-5.5").contains("the strong tier moves");
        assertThat(fx.runner.callsWith("-p")).hasSize(3);
        assertThat(ctx.shared().get(ModelIdsProbe.ACCEPTED_KEY)).isEqualTo(List.of("claude-sonnet-5.5", "claude-opus-5.5", "claude-haiku-5.5"));
    }

    @Test
    void everyRunNamesTheModelAndPinsTheCli(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        ProbeContext ctx = fx.ctx();

        new ModelIdsProbe().run(ctx);

        ProcessRunner.Request r = fx.runner.callsWith("--model", "claude-opus-5.5").get(0);
        assertThat(r.command()).startsWith("copilot", "--no-auto-update", "-p", "Reply with one word: ok", "--output-format", "json");
        assertThat(r.workDir().toString()).startsWith(ctx.runDir().toString());
        assertThat(r.logFile().toString()).startsWith(ctx.runDir().toString());
    }

    @Test
    void anOpusIdThatIsRefusedLeavesTheStrongTierAndListsTheClaudeIds(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.runner.onArgs(ProcessRunner.Result.of(1, REFUSAL), "--model", "claude-opus-5.5");

        Outcome o = new ModelIdsProbe().run(fx.ctx());

        assertThat(o.status()).isEqualTo(Status.PASS);
        assertThat(o.settings()).isEmpty();
        assertThat(o.evidence()).contains("not accepted").contains("one message for both").contains("claude-opus-5")
                .contains("The strong tier stays claude-sonnet-5.5");
    }

    @Test
    void aTierModelThatIsRefusedFailsAndSetsNothing(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.runner.onArgs(ProcessRunner.Result.of(1, REFUSAL.replace("opus-5.5\" from", "sonnet-5.5\" from")), "--model", "claude-sonnet-5.5");

        Outcome o = new ModelIdsProbe().run(fx.ctx());

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.settings()).isEmpty();
        assertThat(o.evidence()).contains("a model the platform maps to a tier was not accepted (claude-sonnet-5.5)");
    }

    @Test
    void aCliThatCannotBeStartedIsReportedNotHidden(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.runner.on(c -> c.contains("-p"), ProcessRunner.Result.notStarted("no such program"));

        Outcome o = new ModelIdsProbe().run(fx.ctx());

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.evidence()).contains("accepted: none").contains("could not be started");
    }

    @Test
    void theCostIsOneRunPerModel(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);

        assertThat(new ModelIdsProbe().modelRuns(fx.ctx())).isEqualTo(3);
    }
}
