package aisdlc.probe.checks;

import aisdlc.probe.Probe;
import java.util.List;

/**
 * The registry: checks 1 to 18 of design section 9, in the order they run. Check 2 comes before 3, 4, 13 and 14 (they
 * use the model IDs it found accepted), and 18 comes last (the model-call probes leave sessions for it to read).
 */
public final class Checks {

    private Checks() {
    }

    public static List<Probe> all() {
        return List.of(
                new ProtocolProbe(),
                new ModelIdsProbe(),
                new ModelHonouredProbe(),
                new RepoInstructionsProbe(),
                new PluginCopyProbe(),
                ManualProbe.hooksScoped(),
                new GuardFormProbe(),
                new CliSettingsProbe(),
                ManualProbe.uiLater(),
                new IngestProbe(),
                ManualProbe.evalOnly(),
                ManualProbe.adoHandSteps(),
                new LongCallProbe(),
                new GuardsInSubagentProbe(),
                ManualProbe.permissionPrompts(),
                new NetworkProbe(),
                new ValidatorProbe(),
                new SessionLogProbe());
    }
}
