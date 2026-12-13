package aisdlc.copilot;

import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * How the engine is reached: what {@link EngineLocator} found, for {@link EngineFactory#create}.
 *
 * <ul>
 *   <li>{@code cli} (the default, D-053): the installed Copilot CLI at {@code cliPath}, started as a child on stdio
 *       ({@code forStdio(path)} in 1.0.34, {@code forSpawnedStdio(path)} in 2.x). {@code mode} is null.</li>
 *   <li>{@code mirror} (the last fallback): the engine JAR on the class path through {@code loader.path}; no
 *       {@code cliPath}; {@code mode} is {@code in-process} or {@code spawned} (DD-17). Only the current SDK can use it
 *       (O-58).</li>
 * </ul>
 *
 * @param source      {@link #SOURCE_CLI} or {@link #SOURCE_MIRROR}
 * @param cliPath     the CLI program for {@code cli}; null for {@code mirror}
 * @param mode        {@link #MODE_IN_PROCESS} or {@link #MODE_SPAWNED} for {@code mirror}; null for {@code cli}
 * @param environment the child's whole environment ({@link ChildEnvironment}); copied, unmodifiable, in order
 */
public record EngineConnection(String source, Path cliPath, String mode, Map<String, String> environment) {

    public static final String SOURCE_CLI = "cli";
    public static final String SOURCE_MIRROR = "mirror";
    public static final String MODE_IN_PROCESS = "in-process";
    public static final String MODE_SPAWNED = "spawned";

    public EngineConnection {
        if (SOURCE_CLI.equals(source)) {
            Objects.requireNonNull(cliPath, "a cli connection needs the CLI's path");
            mode = null;
        } else if (SOURCE_MIRROR.equals(source)) {
            if (!MODE_IN_PROCESS.equals(mode) && !MODE_SPAWNED.equals(mode)) {
                throw new IllegalArgumentException("a mirror connection's mode is in-process or spawned, not " + mode);
            }
            cliPath = null;
        } else {
            throw new IllegalArgumentException("a connection's source is cli or mirror, not " + source);
        }
        environment = environment == null ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(environment));
    }

    /** The installed CLI, started as a child. */
    public static EngineConnection cli(Path cliPath, Map<String, String> environment) {
        return new EngineConnection(SOURCE_CLI, cliPath, null, environment);
    }

    /** The engine JAR from the mirror, in-process or spawned. */
    public static EngineConnection mirror(String mode, Map<String, String> environment) {
        return new EngineConnection(SOURCE_MIRROR, null, mode, environment);
    }

    public boolean isMirror() {
        return SOURCE_MIRROR.equals(source);
    }

    /** Names the variables' count only: the environment may hold secrets, and this text can reach a log. */
    @Override
    public String toString() {
        return "EngineConnection[source=" + source + ", cliPath=" + cliPath + ", mode=" + mode + ", environment="
                + environment.size() + " variables]";
    }
}
