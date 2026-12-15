package aisdlc.install;

import aisdlc.core.AisdlcException;
import aisdlc.core.ProcessRunner;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Gets one version of the three artefacts from the internal Maven feed, through {@code mvn dependency:copy} (O-15).
 * The coordinates are a guess: the pipeline owns them (O-42), so the three are constants here.
 */
public final class MavenFeed {

    public static final String PLATFORM = "aisdlc:aisdlc-platform:%s:zip";
    public static final String TOOL = "aisdlc:aisdlc:%s:jar";
    public static final String UI = "aisdlc:aisdlc-ui:%s:jar";
    public static final String ENV_MVN = "AISDLC_MVN";
    private static final Duration TIMEOUT = Duration.ofMinutes(10);

    private final ProcessRunner runner;
    private final List<String> mvn;

    public MavenFeed(ProcessRunner runner, List<String> mvnLaunch) {
        this.runner = runner;
        this.mvn = List.copyOf(mvnLaunch);
    }

    /** {@code mvn} from {@code AISDLC_MVN}, else the {@code PATH}. */
    public static MavenFeed forEnvironment(InstallEnvironment env) {
        Function<String, String> e = env.env();
        String explicit = e.apply(ENV_MVN);
        Path found = explicit != null && !explicit.isBlank() ? Path.of(explicit)
                : Executables.find("mvn", e.apply("PATH") != null ? e.apply("PATH") : e.apply("Path"));
        if (found == null) {
            throw AisdlcException.refused("Maven (mvn) was not found on the PATH; it is needed to fetch a version from the feed."
                    + " Use --from <dir> with the three artefacts instead.");
        }
        return new MavenFeed(env.runner(), Executables.launch(found));
    }

    /**
     * Copies {@code aisdlc-platform-<v>.zip}, {@code aisdlc-<v>.jar} and {@code aisdlc-ui-<v>.jar} into {@code target}
     * (created), which then looks like a {@code --from} folder.
     */
    public void fetch(String version, Path target) {
        try {
            Files.createDirectories(target);
        } catch (IOException e) {
            throw AisdlcException.internal("cannot create " + target + ": " + e.getMessage(), e);
        }
        copy(String.format(PLATFORM, version), target);
        copy(String.format(TOOL, version), target);
        copy(String.format(UI, version), target);
    }

    /**
     * Copies the Copilot engine JAR ({@code com.microsoft:copilot-sdk-runtime:<v>:jar:win32-x64}, 1c spec 14.2) unchanged
     * from the mirror into {@code runtimeDir}, which {@code aisdlc-ui.cmd} passes as {@code loader.path}. Only for
     * {@code ui.runtime.source: mirror}. It is never repackaged (R-16).
     */
    public void fetchRuntime(String sdkVersion, Path runtimeDir) {
        try {
            Files.createDirectories(runtimeDir);
        } catch (IOException e) {
            throw AisdlcException.internal("cannot create " + runtimeDir + ": " + e.getMessage(), e);
        }
        copy(UiRuntime.artifact(sdkVersion), runtimeDir);
    }

    private void copy(String artifact, Path target) {
        List<String> cmd = new ArrayList<>(mvn);
        cmd.addAll(List.of("-B", "-q", "dependency:copy", "-Dartifact=" + artifact,
                "-DoutputDirectory=" + target, "-Dmdep.useBaseVersion=true"));
        ProcessRunner.Result r = runner.run(ProcessRunner.Request.of(cmd, null, TIMEOUT));
        if (!r.ok()) {
            throw AisdlcException.refused("Maven could not fetch " + artifact + ": "
                    + (r.notStarted() ? r.startError() : r.timedOut() ? "timed out" : lastLines(r.out())) + hint(artifact));
        }
    }

    /** aisdlc's build publishes nothing to a feed, so the usual reason for a miss is that nobody put the files there. */
    private static String hint(String artifact) {
        return artifact.startsWith("aisdlc:") ? ". --version works only when your platform team puts the release files into the Maven "
                + "feed. Otherwise use the folder they gave you: aisdlc update --from <folder>" : "";
    }

    private static String lastLines(String out) {
        String[] lines = out == null ? new String[0] : out.strip().split("\n");
        int from = Math.max(0, lines.length - 3);
        return String.join(" | ", java.util.Arrays.copyOfRange(lines, from, lines.length)).strip();
    }
}
