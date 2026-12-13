package aisdlc.runner;

import aisdlc.copilot.PermissionGate;
import aisdlc.copilot.SessionSpec;
import aisdlc.copilot.ToolGate;
import aisdlc.core.AisdlcException;
import aisdlc.core.InstallInfo;
import aisdlc.core.UserHome;
import aisdlc.engine.Answer;
import aisdlc.engine.Engine;
import aisdlc.guard.GuardState;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Every option of an agent step's session (section 5.4), from the engine's {@code agent} answer. The adapter maps each
 * field to its SDK's call, on open and again on every resume (5.6), and adds what is the same for every session
 * (telemetry off, streaming on, subagent events on).
 *
 * <table>
 *   <caption>The fields</caption>
 *   <tr><td>working directory</td><td>the repo root</td></tr>
 *   <tr><td>agent</td><td>{@code answer.agent.name}, qualified ({@code aisdlc:griller}; laptop checks 3b, 4b)</td></tr>
 *   <tr><td>model</td><td>{@code answer.agent.model}, the tier model (D-058)</td></tr>
 *   <tr><td>plugin folders</td><td>{@link RunnerSettings#pluginDirs()}: {@code install.json}'s rendered plugins (O-59)</td></tr>
 *   <tr><td>skills, agents, instructions, hooks</td><td>{@code .github/skills}, {@code .github/agents},
 *       {@code .github/instructions}, {@code .github/hooks}, each only when it exists</td></tr>
 *   <tr><td>excluded tools</td><td>{@code guards.webTools}, with the guard's own web tools (O-68)</td></tr>
 *   <tr><td>disabled MCP servers</td><td>{@code ui.disabledMcpServers} (O-68)</td></tr>
 *   <tr><td>client name</td><td>{@code aisdlc-ui}</td></tr>
 *   <tr><td>tool gate, permission gate</td><td>the guards (7.1), the permission handler (7.2)</td></tr>
 * </table>
 *
 * No folder that does not exist is passed: an empty list leaves the option unset.
 */
public final class SessionSpecs {

    /** The prefix of the platform plugin's agents. */
    public static final String PLATFORM_PREFIX = "aisdlc:";

    private final Engine repo;
    private final RunnerSettings settings;

    public SessionSpecs(Engine repo, RunnerSettings settings) {
        this.repo = Objects.requireNonNull(repo, "repo");
        this.settings = Objects.requireNonNull(settings, "settings");
    }

    /**
     * The spec of an {@code agent} answer's session.
     *
     * @throws AisdlcException (internal) when the answer is not an agent answer
     */
    public SessionSpec forAgent(Answer answer, ToolGate toolGate, PermissionGate permissionGate) {
        if (answer == null || answer.agent == null || answer.agent.name == null || answer.agent.name.isBlank()) {
            throw AisdlcException.internal("a session needs an agent answer with the agent's name");
        }
        Path root = repo.root();
        return new SessionSpec(root, qualified(answer.agent.name), blankToNull(answer.agent.model),
                existing(settings.pluginDirs()),
                existing(List.of(root.resolve(".github/skills"))),
                existing(List.of(root.resolve(".github/agents"))),
                existing(List.of(root.resolve(".github/instructions"))),
                existing(List.of(root.resolve(".github/hooks"))),
                excludedTools(),
                settings.disabledMcpServers(),
                SessionSpec.CLIENT_NAME,
                toolGate, permissionGate);
    }

    /** {@code guards.webTools} of the repo's configuration, with the guard's defaults; in that order, without repeats. */
    public List<String> excludedTools() {
        Set<String> out = new LinkedHashSet<>();
        for (String t : repo.config().getStringList("guards.webTools")) {
            if (t != null && !t.isBlank()) {
                out.add(t.strip());
            }
        }
        out.addAll(GuardState.DEFAULT_WEB_TOOLS);
        return List.copyOf(out);
    }

    /**
     * The agent's name as the SDK selects it: qualified with its plugin's prefix. The engine's answers already name
     * {@code aisdlc:griller}; a plain name (a configured {@code agents.*} without a prefix) gets the platform's prefix,
     * since a plain name is not found (laptop check 4b).
     */
    public static String qualified(String agent) {
        String a = agent == null ? "" : agent.strip();
        if (a.isEmpty() || a.contains(":")) {
            return a;
        }
        return PLATFORM_PREFIX + a;
    }

    /** The rendered plugin folders {@code install.json} in {@code home} names, in its order, that exist (O-59). */
    public static List<Path> pluginFolders(UserHome home) {
        return home == null ? List.of() : pluginFolders(InstallInfo.read(home));
    }

    /** The plugin folders an install record names that exist; none for null. */
    public static List<Path> pluginFolders(InstallInfo info) {
        return info == null ? List.of() : existing(info.pluginFolders());
    }

    /** The folders of the list that exist, absolute and normalised, without repeats. */
    public static List<Path> existing(List<Path> dirs) {
        List<Path> out = new ArrayList<>();
        if (dirs == null) {
            return out;
        }
        for (Path d : dirs) {
            if (d == null) {
                continue;
            }
            Path p = d.toAbsolutePath().normalize();
            if (Files.isDirectory(p) && !out.contains(p)) {
                out.add(p);
            }
        }
        return out;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
