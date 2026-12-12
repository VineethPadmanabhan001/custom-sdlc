package aisdlc.install;

import java.nio.file.Path;

/**
 * What {@code aisdlc doctor --probe} runs (WP25, DD-25). {@code aisdlc-install} cannot depend on {@code aisdlc-probe},
 * so the probe module registers an implementation as a {@link java.util.ServiceLoader} service
 * ({@code META-INF/services/aisdlc.install.ProbeHandler}); {@code DoctorCommand} loads it. Without one, {@code --probe}
 * says the build has no probe.
 */
public interface ProbeHandler {

    /**
     * The options of the command line.
     *
     * @param allowModelCalls {@code --allow-model-calls}: run the probes that cost premium requests
     * @param docx            {@code --docx <file>}: a real export for probe 10, or null
     * @param json            {@code --json}
     */
    record Options(boolean allowModelCalls, Path docx, boolean json) { }

    /** Runs the probes; {@code env.out()} is where the lines go. Returns the exit code. */
    int run(InstallEnvironment env, Options options);
}
