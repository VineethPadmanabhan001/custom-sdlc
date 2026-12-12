package probe;

import com.microsoft.copilot.CopilotClient;
import com.microsoft.copilot.CopilotSession;
import com.microsoft.copilot.generated.rpc.SessionCommandsInvokeParams;
import com.microsoft.copilot.generated.rpc.SessionCommandsListParams;
import com.microsoft.copilot.generated.rpc.SlashCommandAgentPromptResult;
import com.microsoft.copilot.generated.rpc.SlashCommandInfo;
import com.microsoft.copilot.generated.rpc.SlashCommandInvocationResult;
import com.microsoft.copilot.rpc.CopilotClientMode;
import com.microsoft.copilot.rpc.CopilotClientOptions;
import com.microsoft.copilot.rpc.CreateSessionInstructionOptions;
import com.microsoft.copilot.rpc.CreateSessionOptions;
import com.microsoft.copilot.rpc.ResumeSessionOptions;
import com.microsoft.copilot.rpc.RuntimeConnection;
import com.microsoft.copilot.rpc.SessionAgentOptions;
import com.microsoft.copilot.rpc.SessionEventOptions;
import com.microsoft.copilot.rpc.SessionGitHubOptions;
import com.microsoft.copilot.rpc.SessionInstructionOptions;
import com.microsoft.copilot.rpc.SessionPermissionOptions;
import com.microsoft.copilot.rpc.SessionPluginOptions;
import com.microsoft.copilot.rpc.SessionSkillOptions;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Everything that touches the SDK's option classes, for the CURRENT SDK (com.microsoft:copilot-sdk 2.x).
 * The legacy SDK (com.github:copilot-sdk-java 1.x) has its own copy of this file in src/probe/sdk-legacy.
 * The build copies the matching one next to SdkProbe.java.
 */
final class SdkAdapter {
    private SdkAdapter() {
    }

    static final String FLAVOR = "current (com.microsoft:copilot-sdk)";

    /** Connection kinds: inprocess (SDK's own engine), stdio (the engine's wrapper exe), installed (the CLI at a.cliPath). */
    static CopilotClient newClient(SdkProbe.Args a) {
        CopilotClientOptions o = new CopilotClientOptions().setMode(CopilotClientMode.CODING_AGENT);
        if ("installed".equalsIgnoreCase(a.connection)) {
            o.setRuntime(RuntimeConnection.forSpawnedStdio(a.cliPath));
        } else if ("stdio".equalsIgnoreCase(a.connection)) {
            o.setRuntime(RuntimeConnection.forSpawnedStdio());
        } else {
            o.setRuntime(RuntimeConnection.forInProcess());
        }
        return new CopilotClient(o);
    }

    static CopilotSession create(CopilotClient c, SdkProbe.Args a, SdkProbe.Turn t, String model, String selectedAgent)
            throws Exception {
        CreateSessionOptions o = new CreateSessionOptions()
                .setWorkingDirectory(a.repo.toString())
                .setPermissions(new SessionPermissionOptions().setOnRequest(SdkProbe.permissions(a)))
                .setGitHub(new SessionGitHubOptions().setTelemetryEnabled(false))
                .setSkills(new SessionSkillOptions().setDirectories(SdkProbe.dirs(a.skills)))
                .setAgents(new SessionAgentOptions().setDirectories(SdkProbe.dirs(a.agents)))
                .setInstructions(new CreateSessionInstructionOptions().setDirectories(SdkProbe.dirs(a.instructions)))
                .setEvents(new SessionEventOptions().setOnEvent(ev -> SdkProbe.onEvent(t, ev)));
        if (model != null) {
            o.setModel(model);
        }
        if (selectedAgent != null) {
            o.getAgents().setSelected(selectedAgent);
        }
        if (!a.plugins.isEmpty()) {
            o.setPlugins(new SessionPluginOptions().setDirectories(strings(a.plugins)));
        }
        return SdkProbe.await(c.createSession(o), 120);
    }

    static CopilotSession resume(CopilotClient c, SdkProbe.Args a, SdkProbe.Turn t, String id, boolean supply)
            throws Exception {
        ResumeSessionOptions r = new ResumeSessionOptions()
                .setPermissions(new SessionPermissionOptions().setOnRequest(SdkProbe.permissions(a)))
                .setGitHub(new SessionGitHubOptions().setTelemetryEnabled(false))
                .setEvents(new SessionEventOptions().setOnEvent(ev -> SdkProbe.onEvent(t, ev)));
        if (supply) {
            r.setWorkingDirectory(a.repo.toString())
                    .setSkills(new SessionSkillOptions().setDirectories(SdkProbe.dirs(a.skills)))
                    .setAgents(new SessionAgentOptions().setDirectories(SdkProbe.dirs(a.agents)))
                    .setInstructions(new SessionInstructionOptions().setDirectories(SdkProbe.dirs(a.instructions)));
            if (!a.plugins.isEmpty()) {
                r.setPlugins(new SessionPluginOptions().setDirectories(strings(a.plugins)));
            }
        }
        return SdkProbe.await(c.resumeSession(id, r), 120);
    }

    /** One row per model: id, name, vendor, policy (as JSON). */
    static List<String[]> models(CopilotClient c) throws Exception {
        List<String[]> rows = new ArrayList<>();
        for (var m : SdkProbe.await(c.listModels(), 90)) {
            rows.add(new String[]{m.id(), m.name(), m.vendor(), SdkProbe.json(m.policy(), 80)});
        }
        return rows;
    }

    /**
     * Asks the runtime for the prompt behind a user-invocable skill (session.commands.list, then invoke).
     * Experimental SDK calls. Returns the prompt to send, or null when the runtime answered another way.
     */
    static String skillPrompt(CopilotSession s, SdkProbe.Turn t, String skill) throws Exception {
        var list = SdkProbe.await(s.getRpc().commands.list(
                SessionCommandsListParams.builder().includeBuiltins(false).includeSkills(true).build()), 30);
        String name = null;
        if (list != null && list.commands() != null) {
            for (SlashCommandInfo c : list.commands()) {
                JsonNode n = SdkProbe.JSON.valueToTree(c);
                String cname = n.path("name").asText(null);
                String cskill = n.path("skillName").asText(null);
                SdkProbe.note("command: " + cname + " | skillName=" + cskill + " | plugin=" + n.path("pluginName").asText(null)
                        + " | source=" + n.path("source").asText(null) + " | kind=" + n.path("kind").asText(null));
                if (name == null && (skill.equals(cskill) || skill.equals(cname)
                        || (cname != null && cname.endsWith(":" + skill)))) {
                    name = cname;
                }
            }
        }
        if (name == null) {
            SdkProbe.note("commands.list has no command for skill " + skill + "; trying the plain name anyway");
            name = skill;
        }
        SdkProbe.log("  INVOKE (" + t.label + "): session.commands.invoke(name=" + name + ")");
        SlashCommandInvocationResult r = SdkProbe.await(
                s.getRpc().commands.invoke(SessionCommandsInvokeParams.builder().name(name).input("").build()), 60);
        SdkProbe.note("commands.invoke result: kind=" + (r == null ? "null" : r.getKind()) + " " + SdkProbe.json(r, 300));
        if (r instanceof SlashCommandAgentPromptResult ap && ap.getPrompt() != null) {
            return ap.getPrompt();
        }
        return null;
    }

    static Object skillsDiagnostics(CopilotSession s) throws Exception {
        return SdkProbe.await(s.getRpc().skills.getDiagnostics(), 60);
    }

    private static List<String> strings(List<Path> paths) {
        return paths.stream().map(Path::toString).collect(Collectors.toList());
    }
}
