package aisdlc.probe.checks;

import aisdlc.install.CopilotCli;
import aisdlc.probe.Compat;
import aisdlc.probe.Mode;
import aisdlc.probe.Outcome;
import aisdlc.probe.ProbeContext;
import java.util.Optional;

/**
 * Check 8: is the CLI pinned? {@code copilot --no-auto-update --version} must print the tested version (without the flag
 * the launcher hands over to a newer cached CLI; laptop check 8a), and {@code COPILOT_AUTO_UPDATE=false} must be set in
 * the user environment. The probe never starts the CLI without the flag. No model call.
 */
final class CliSettingsProbe extends BaseProbe {

    CliSettingsProbe() {
        super("8", "The CLI is pinned: tested version, auto-update off", Mode.AUTO);
    }

    @Override
    public Outcome run(ProbeContext ctx) {
        CopilotCli cli = ctx.env().copilot();
        if (cli == null) {
            return Outcome.fail("the Copilot CLI was not found on the PATH (set AISDLC_COPILOT to its path)");
        }
        Optional<String> version = cli.version();
        if (version.isEmpty()) {
            return Outcome.fail("`copilot --no-auto-update --version` gave no version");
        }
        Compat compat = Compat.read(ctx.locations());
        String v = version.get();
        boolean tested = compat.copilotVersions().contains(v);
        String userVar;
        try {
            userVar = ctx.env().userEnv().get("COPILOT_AUTO_UPDATE");
        } catch (RuntimeException e) {
            return Outcome.fail("CLI " + v + "; the user environment could not be read (" + e.getClass().getSimpleName() + ")");
        }
        boolean off = userVar != null && userVar.strip().equalsIgnoreCase("false");
        String inProcess = ctx.env().env().apply("COPILOT_AUTO_UPDATE");
        boolean processOff = inProcess != null && inProcess.strip().equalsIgnoreCase("false");

        StringBuilder e = new StringBuilder("CLI " + v + " with --no-auto-update; ");
        e.append(!compat.found() ? "no compatibility.yaml, so the version is not compared; "
                : tested ? "it is among the tested versions " + compat.copilotVersions() + "; "
                : "it is NOT among the tested versions " + compat.copilotVersions() + "; ");
        e.append("COPILOT_AUTO_UPDATE in the user environment: ").append(userVar == null ? "not set" : off ? "false" : "set to something else");
        if (off && !processOff) {
            e.append(" (this shell started before it was set, so only new shells see it)");
        }
        e.append(". No telemetry setting is checked: CLI 1.0.96 has none (D-059).");
        if (!off) {
            return Outcome.fail(e + " Run: aisdlc setup --team <name>");
        }
        if (compat.found() && !tested) {
            return Outcome.fail(e.toString());
        }
        return compat.found() ? Outcome.pass(e.toString()) : Outcome.info(e.toString());
    }
}
