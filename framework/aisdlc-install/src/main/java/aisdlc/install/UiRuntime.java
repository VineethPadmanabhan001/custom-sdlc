package aisdlc.install;

import aisdlc.core.AisdlcException;
import aisdlc.core.Config;
import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * The UI's engine folder {@code <user home>\runtime} (1c spec 14.2). {@code aisdlc-ui.cmd} always passes it as
 * {@code -Dloader.path}. It is empty with {@code ui.runtime.source: cli}. With {@code mirror}, {@code setup} and
 * {@code update} fetch {@code com.microsoft:copilot-sdk-runtime:<v>:jar:win32-x64} into it, unchanged, from the internal
 * Maven mirror; {@code <v>} is the version of the current SDK in the UI jar ({@code compatibility.yaml}'s
 * {@code sdk.current}).
 */
final class UiRuntime {

    static final String GROUP_ARTIFACT = "com.microsoft:copilot-sdk-runtime";
    static final String CLASSIFIER = "win32-x64";
    static final String PREFIX = "copilot-sdk-runtime-";

    private UiRuntime() {
    }

    /** The Maven coordinates of the engine JAR: {@code com.microsoft:copilot-sdk-runtime:<v>:jar:win32-x64}. */
    static String artifact(String sdkVersion) {
        return GROUP_ARTIFACT + ":" + sdkVersion + ":jar:" + CLASSIFIER;
    }

    /** The file name {@code dependency:copy} gives it: {@code copilot-sdk-runtime-<v>-win32-x64.jar}. */
    static String engineJarName(String sdkVersion) {
        return PREFIX + sdkVersion + "-" + CLASSIFIER + ".jar";
    }

    /** {@code ui.runtime.source} is {@code mirror}. */
    static boolean isMirror(Config config) {
        return config != null && "mirror".equalsIgnoreCase(config.getString("ui.runtime.source", "cli").strip());
    }

    /**
     * The current SDK's version from {@code compatibility.yaml}'s {@code sdk.current}
     * ({@code com.microsoft:copilot-sdk:2.0.12} gives {@code 2.0.12}); null when there is none.
     */
    static String currentSdkVersion(JsonNode compat) {
        if (compat == null) {
            return null;
        }
        String coordinates = compat.path("sdk").path("current").asText("").strip();
        int colon = coordinates.lastIndexOf(':');
        String v = colon >= 0 ? coordinates.substring(colon + 1).strip() : "";
        return v.isEmpty() ? null : v;
    }

    /** {@link #currentSdkVersion(JsonNode)} of the platform home's {@code compatibility.yaml}; null when unreadable. */
    static String currentSdkVersion(Path platformHome) {
        Path f = platformHome == null ? null : platformHome.resolve("compatibility.yaml");
        if (f == null || !Files.isRegularFile(f)) {
            return null;
        }
        try {
            return currentSdkVersion(Json.readYamlTree(f));
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * With {@code ui.runtime.source: mirror}: fetches the engine JAR into {@code <user home>\runtime}, then removes the
     * engine JARs of other versions (two on {@code loader.path} would leave the SDK to pick one). With {@code cli} it
     * does nothing, and never starts Maven. A failure refuses the command before it changes the machine.
     */
    static void fetchIfMirror(InstallEnvironment env, Config config, Path platformHome) {
        if (!isMirror(config)) {
            return;
        }
        String sdk = config.getString("ui.sdk", "legacy").strip();
        if (!"current".equalsIgnoreCase(sdk)) {
            env.say("WARN  ui.runtime.source is mirror but ui.sdk is '" + sdk + "': the UI refuses that pair (no engine JAR exists"
                    + " for the legacy SDK). The engine JAR is fetched anyway; set ui.sdk: current in platform.yaml or"
                    + " platform.local.yaml (aisdlc doctor --probe check 1 writes it).");
        }
        String version = currentSdkVersion(platformHome);
        if (version == null) {
            throw AisdlcException.refused("ui.runtime.source is mirror, but " + platformHome.resolve("compatibility.yaml")
                    + " names no current SDK version (sdk.current), so the engine JAR to fetch is not known");
        }
        Path runtime = env.userHome().runtimeDir();
        MavenFeed.forEnvironment(env).fetchRuntime(version, runtime);
        Path jar = runtime.resolve(engineJarName(version));
        if (!Files.isRegularFile(jar)) {
            throw AisdlcException.refused("Maven ran, but " + jar + " is not there. The mirror may name the engine JAR differently"
                    + " (expected " + artifact(version) + ").");
        }
        for (Path other : engineJars(runtime)) {
            if (!other.getFileName().toString().equals(jar.getFileName().toString())) {
                try {
                    Files.deleteIfExists(other);
                } catch (IOException e) {
                    env.say("WARN  cannot delete the old engine JAR " + other + ": " + e.getMessage()
                            + "; delete it by hand, so the SDK finds only " + jar.getFileName());
                }
            }
        }
        env.say("OK    engine JAR " + jar.getFileName() + " fetched from the mirror into " + runtime);
    }

    /** The engine JARs ({@code copilot-sdk-runtime-*.jar}) in a folder. */
    static List<Path> engineJars(Path runtime) {
        List<Path> out = new ArrayList<>();
        if (!Files.isDirectory(runtime)) {
            return out;
        }
        try (DirectoryStream<Path> s = Files.newDirectoryStream(runtime, PREFIX + "*.jar")) {
            for (Path p : s) {
                out.add(p);
            }
        } catch (IOException e) {
            // none readable: nothing to list
        }
        out.sort(null);
        return out;
    }
}
