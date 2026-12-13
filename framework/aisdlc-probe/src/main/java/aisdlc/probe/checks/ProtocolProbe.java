package aisdlc.probe.checks;

import aisdlc.install.CopilotCli;
import aisdlc.install.ProtocolPing;
import aisdlc.probe.Compat;
import aisdlc.probe.Mode;
import aisdlc.probe.Outcome;
import aisdlc.probe.ProbeContext;

/**
 * Check 1: does the UI's SDK drive the installed CLI? The raw protocol {@code ping} (no SDK, no model call) tells which
 * protocol the CLI speaks, and that picks the SDK: the legacy one for protocols 2 and 3, the current one for 4. Laptop
 * check 1b found protocol 3 on CLI 1.0.96; the VDI's CLI may differ.
 *
 * <p>A ping cannot show that the SDK reuses the CLI's sign-in or works through the proxy and the custom CA; the
 * evidence says so, and checks 2 and 16 (real requests) are where those would show.
 */
final class ProtocolProbe extends BaseProbe {

    ProtocolProbe() {
        super("1", "The UI's SDK drives the installed CLI (protocol ping)", Mode.AUTO, "ui.sdk");
    }

    @Override
    public Outcome run(ProbeContext ctx) {
        CopilotCli cli = ctx.env().copilot();
        if (cli == null) {
            return Outcome.fail("the Copilot CLI was not found on the PATH (set AISDLC_COPILOT to its path)");
        }
        ProtocolPing.Result ping = ctx.env().ping().ping(cli.launchCommand());
        if (!ping.ok() || ping.protocolVersion() == null) {
            return Outcome.fail("the raw ping gave no protocol version: " + ping.message());
        }
        int v = ping.protocolVersion();
        Compat compat = Compat.read(ctx.locations());
        String source = compat.found() ? "" : " (no compatibility.yaml found: the ranges of the spec's example were used)";
        String limits = " A ping does not show the SDK's sign-in, proxy or custom CA: checks 2 and 16 make real requests.";
        if (compat.legacyProtocols().contains(v)) {
            return Outcome.pass("the CLI speaks protocol " + v + ": the legacy SDK (com.github:copilot-sdk-java) drives it"
                    + source + "." + limits, Outcome.setting("ui.sdk", "legacy"));
        }
        if (compat.currentProtocols().contains(v)) {
            return Outcome.pass("the CLI speaks protocol " + v + ": the current SDK (com.microsoft:copilot-sdk) drives it"
                    + source + "." + limits, Outcome.setting("ui.sdk", "current"));
        }
        return Outcome.fail("the CLI speaks protocol " + v + ", outside both SDK ranges (legacy " + compat.legacyProtocols()
                + ", current " + compat.currentProtocols() + "): the UI cannot drive it, so ui.sdk is left unset. Design check 1:"
                + " move the image to a CLI that speaks protocol 4, or set ui.runtime.source: mirror" + source + ".");
    }
}
