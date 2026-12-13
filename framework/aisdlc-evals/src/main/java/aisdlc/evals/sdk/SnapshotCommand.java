package aisdlc.evals.sdk;

import aisdlc.core.AisdlcException;
import aisdlc.core.Feature;
import aisdlc.core.ProcessRunner;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/** {@code snapshot}: keeps what a grilling run left in its workspace, as {@code sdk-run} does for the SDK route (see {@link RunSnapshot}). */
@Command(name = "snapshot", mixinStandardHelpOptions = true,
        description = "Copy the files of a finished grilling run (questions, findings, state, brief, tool log) to a folder."
                + " The parity check reads them. Starts no model.")
public final class SnapshotCommand implements Callable<Integer> {

    @Option(names = "--workspace", required = true, description = "The eval workspace.")
    Path workspace;

    @Option(names = "--feature", required = true, description = "The feature name.")
    String feature;

    @Option(names = "--to", required = true, description = "The folder to write (created), usually <out>/run.")
    Path to;

    @Spec
    CommandSpec spec;

    @Override
    public Integer call() {
        Feature.require(feature);
        if (!Files.isDirectory(workspace)) {
            throw AisdlcException.usage("the workspace is not a folder: " + workspace);
        }
        List<String> written = RunSnapshot.take(workspace, feature, to, ProcessRunner.system());
        PrintWriter w = spec.commandLine().getOut();
        w.print("Snapshot of " + feature + " in " + to + ": " + String.join(", ", written) + "\n");
        w.flush();
        return 0;
    }
}
