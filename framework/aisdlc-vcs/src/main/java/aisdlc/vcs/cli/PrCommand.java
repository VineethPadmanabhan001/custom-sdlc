package aisdlc.vcs.cli;

import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Spec;

/**
 * {@code aisdlc pr record|merged|status|retarget}. WP21 adds {@code open} to this command when it registers it
 * ({@code commandLine.addSubcommand}). {@code record} and {@code merged} are for the developer only; the guard enforces that.
 */
@Command(name = "pr", description = "Pull requests of the feature: open, record, merged, status, retarget.",
        subcommands = {PrRecordCommand.class, PrMergedCommand.class, PrStatusCommand.class, PrRetargetCommand.class})
public class PrCommand implements Runnable {

    @Spec
    CommandSpec spec;

    @Override
    public void run() {
        throw new ParameterException(spec.commandLine(), "pr needs a subcommand: open, record, merged, status or retarget");
    }
}
