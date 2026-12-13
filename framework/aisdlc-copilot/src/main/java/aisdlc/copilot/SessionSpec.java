package aisdlc.copilot;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/**
 * Every option of one session (section 5.4). WP32's {@code SessionSpecs} makes it from an {@code agent} answer; the
 * adapter maps each field to its SDK's call, on {@link CopilotEngine#open} and again on every
 * {@link CopilotEngine#resume} (section 5.6). The adapter adds what is the same for every session: telemetry off,
 * streaming on (message deltas dropped), subagent events on, the event listener. It sets nothing else: no user-input,
 * elicitation, exit-plan or auto-mode handler (O-67), no permission mode, no custom agents, no MCP servers, no Copilot
 * home.
 *
 * <p>The lists are copied; null gives an empty list. A folder list holds only folders that exist; an empty list means
 * the option is not set.
 *
 * @param workingDirectory   the repo root
 * @param agent              the agent to select, qualified ({@code aisdlc:griller}; laptop checks 3b, 4b)
 * @param model              the tier model ({@code answer.agent.model}, D-058); null leaves the engine's default
 * @param pluginDirs         the rendered platform and team kit plugin folders from {@code install.json} (O-59)
 * @param skillDirs          {@code .github/skills}, when it exists
 * @param agentDirs          {@code .github/agents}, when it exists
 * @param instructionDirs    {@code .github/instructions}, when it exists (design 4.3)
 * @param hookDirs           {@code .github/hooks}, when it exists (design 4.4)
 * @param excludedTools      {@code guards.webTools} (O-68)
 * @param disabledMcpServers {@code ui.disabledMcpServers} (O-68)
 * @param clientName         {@code aisdlc-ui} ({@link #CLIENT_NAME}); null leaves it unset
 * @param toolGate           the guards as a Java callback (section 7.1); required
 * @param permissionGate     the permission handler (section 7.2); required
 */
public record SessionSpec(Path workingDirectory, String agent, String model,
                          List<Path> pluginDirs, List<Path> skillDirs, List<Path> agentDirs, List<Path> instructionDirs,
                          List<Path> hookDirs, List<String> excludedTools, List<String> disabledMcpServers,
                          String clientName, ToolGate toolGate, PermissionGate permissionGate) {

    /** The client name UI sessions give the engine (section 5.4). */
    public static final String CLIENT_NAME = "aisdlc-ui";

    public SessionSpec {
        Objects.requireNonNull(workingDirectory, "workingDirectory");
        if (agent == null || agent.isBlank()) {
            throw new IllegalArgumentException("a session needs the agent to select");
        }
        Objects.requireNonNull(toolGate, "toolGate: every session has the guards as a callback (section 7.1)");
        Objects.requireNonNull(permissionGate, "permissionGate: every session has the permission handler (section 7.2)");
        pluginDirs = copy(pluginDirs);
        skillDirs = copy(skillDirs);
        agentDirs = copy(agentDirs);
        instructionDirs = copy(instructionDirs);
        hookDirs = copy(hookDirs);
        excludedTools = copy(excludedTools);
        disabledMcpServers = copy(disabledMcpServers);
    }

    private static <T> List<T> copy(List<T> list) {
        return list == null ? List.of() : List.copyOf(list);
    }
}
