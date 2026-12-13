package aisdlc.probe.checks;

import aisdlc.install.CopilotCli;
import aisdlc.install.InstallRecord;
import aisdlc.probe.Mode;
import aisdlc.probe.Outcome;
import aisdlc.probe.ProbeContext;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Check 5: is the plugin installed under its own name, and is the installed folder a copy? {@code plugin list} must name
 * {@code aisdlc}; then the folders under {@code <copilot home>\installed-plugins} are looked at (read only): a real folder
 * that differs from the rendered one is a copy, which is why {@code update} reinstalls (laptop check 5b). No model call.
 */
final class PluginCopyProbe extends BaseProbe {

    PluginCopyProbe() {
        super("5", "The aisdlc plugin is installed, and the installed folder is a copy", Mode.AUTO);
    }

    @Override
    public Outcome run(ProbeContext ctx) {
        CopilotCli cli = ctx.env().copilot();
        if (cli == null) {
            return Outcome.fail("the Copilot CLI was not found on the PATH (set AISDLC_COPILOT to its path)");
        }
        CopilotCli.Outcome list = cli.pluginList();
        if (!list.ok()) {
            return Outcome.fail("`copilot plugin list` failed: " + list.reason());
        }
        InstallRecord record = InstallRecord.read(ctx.env().userHome().installJson());
        InstallRecord.Plugin recorded = record == null ? null : record.plugin("aisdlc");
        String mode = recorded == null ? "" : " install.json says mode " + recorded.mode + ".";
        if (!CopilotCli.lists(list.output(), "aisdlc")) {
            return Outcome.fail("`plugin list` does not name aisdlc." + mode + " Run: aisdlc setup --team <name>");
        }
        Path installed = ctx.env().copilotHome().resolve("installed-plugins");
        List<String> kinds = new ArrayList<>();
        if (Files.isDirectory(installed)) {
            try (Stream<Path> walk = Files.walk(installed, 3)) {
                for (Path p : (Iterable<Path>) walk::iterator) {
                    if (p.getFileName().toString().equals("aisdlc") && Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)) {
                        BasicFileAttributes a = Files.readAttributes(p, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                        kinds.add(a.isOther() ? "link" : "copy");
                    } else if (p.getFileName().toString().equals("aisdlc") && Files.isSymbolicLink(p)) {
                        kinds.add("link");
                    }
                }
            } catch (IOException | RuntimeException e) {
                return Outcome.pass("aisdlc is listed by `plugin list`; the installed folder could not be read (" + e.getClass().getSimpleName() + ")." + mode);
            }
        }
        if (kinds.isEmpty()) {
            return Outcome.pass("aisdlc is listed by `plugin list`; no folder named aisdlc under installed-plugins, so whether it is a copy"
                    + " is not shown." + mode);
        }
        String kind = kinds.get(0);
        return Outcome.pass("aisdlc is listed by `plugin list`; the installed folder is a " + kind
                + ("copy".equals(kind) ? ": an update must uninstall and install it again (aisdlc update does)" : ": an edit of the source shows at once")
                + "." + mode);
    }
}
