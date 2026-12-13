package aisdlc.probe;

import aisdlc.install.InstallEnvironment;
import aisdlc.install.ProbeHandler;
import aisdlc.probe.checks.Checks;

/**
 * The {@link ProbeHandler} that {@code aisdlc doctor --probe} finds through {@link java.util.ServiceLoader}
 * ({@code META-INF/services/aisdlc.install.ProbeHandler}, A-17): runs checks 1 to 18 for real.
 */
public final class DoctorProbe implements ProbeHandler {

    @Override
    public int run(InstallEnvironment env, Options options) {
        return new ProbeRunner(env, options, Checks.all(), Routes.real(), Tuning.real()).run();
    }
}
