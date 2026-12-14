package aisdlc.install.cli;

import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import aisdlc.install.Doctor;
import aisdlc.install.DoctorReport;
import aisdlc.install.InstallEnvironment;
import aisdlc.install.ProbeHandler;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.ServiceLoader;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/**
 * {@code aisdlc doctor [--json]} (spec 15.2): one line per check, exit 1 when any fails. With {@code --probe} the work
 * goes to the {@link ProbeHandler} that WP25's module registers.
 */
@Command(name = "doctor", description = "Check the installation: Java, Copilot CLI and protocol, paths, plugins, settings,"
        + " Maven mirror, configuration, guards, knowledge sources. No model call. --probe runs the checks only the target machine can settle.")
public class DoctorCommand implements Callable<Integer> {

    @Option(names = "--json", description = "Print one JSON object instead of lines.")
    boolean json;

    @Option(names = "--probe", description = "Run the self-test of DD-25 and write platform.local.yaml.")
    boolean probe;

    @Option(names = "--allow-model-calls", description = "With --probe: also run the probes that cost premium requests.")
    boolean allowModelCalls;

    @Option(names = "--docx", paramLabel = "<file>", description = "With --probe: a real design export for the ingest probe.")
    Path docx;

    @Option(names = "--sandbox", hidden = true, description = "Read the user variables from <user home>/user-env.json.")
    boolean sandbox;

    @Option(names = "--copilot", hidden = true, paramLabel = "<path>", description = "The Copilot CLI program.")
    String copilot;

    @Spec
    CommandSpec spec;

    private final InstallEnvironment preset;
    private final ProbeHandler probeHandler;

    public DoctorCommand() {
        this(null, null);
    }

    /** For tests: the injected environment, and a probe handler (null: look for a registered one). */
    public DoctorCommand(InstallEnvironment preset, ProbeHandler probeHandler) {
        this.preset = preset;
        this.probeHandler = probeHandler;
    }

    @Override
    public Integer call() {
        PrintWriter out = spec.commandLine().getOut();
        InstallEnvironment env = preset != null ? preset.withOut(out) : InstallEnvironment.real(out, sandbox, copilot);
        if (probe) {
            ProbeHandler handler = probeHandler != null ? probeHandler : load();
            if (handler == null) {
                throw AisdlcException.usage("this build has no probe (aisdlc-probe is not on the class path)");
            }
            return handler.run(env, new ProbeHandler.Options(allowModelCalls, docx, json));
        }
        if (allowModelCalls || docx != null) {
            throw AisdlcException.usage("--allow-model-calls and --docx belong to --probe");
        }
        DoctorReport report = new Doctor(env).run();
        if (json) {
            out.print(Json.pretty(report.toJson()) + "\n");
        } else {
            out.print(report.text());
        }
        out.flush();
        return report.exitCode();
    }

    private static ProbeHandler load() {
        Iterator<ProbeHandler> it = ServiceLoader.load(ProbeHandler.class).iterator();
        return it.hasNext() ? it.next() : null;
    }
}
