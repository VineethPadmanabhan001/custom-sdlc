package probe;

import com.github.copilot.CopilotClient;
import com.github.copilot.CopilotSession;
import com.github.copilot.generated.rpc.SessionCommandsInvokeParams;
import com.github.copilot.generated.rpc.SessionCommandsListParams;
import com.github.copilot.generated.rpc.SlashCommandAgentPromptResult;
import com.github.copilot.generated.rpc.SlashCommandInfo;
import com.github.copilot.generated.rpc.SlashCommandInvocationResult;
import com.github.copilot.rpc.CopilotClientMode;
import com.github.copilot.rpc.CopilotClientOptions;
import com.github.copilot.rpc.ResumeSessionConfig;
import com.github.copilot.rpc.RuntimeConnection;
import com.github.copilot.rpc.SessionConfig;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Everything that touches the SDK's option classes, for the LEGACY SDK (com.github:copilot-sdk-java 1.0.x).
 * The package name com.github.copilot is real here; SdkProbe.java is copied with com.microsoft.copilot renamed to it.
 * The legacy options are flat (SessionConfig.setSkillDirectories ...) instead of grouped.
 */
final class SdkAdapter {
    private SdkAdapter() {
    }

    static final String FLAVOR = "legacy (com.github:copilot-sdk-java)";

    static CopilotClient newClient(SdkProbe.Args a) {
        CopilotClientOptions o = new CopilotClientOptions().setMode(CopilotClientMode.COPILOT_CLI);
        if ("installed".equalsIgnoreCase(a.connection)) {
            o.setConnection(RuntimeConnection.forStdio(a.cliPath));
        } else if ("stdio".equalsIgnoreCase(a.connection)) {
            o.setConnection(RuntimeConnection.forStdio());
        } else {
            o.setConnection(RuntimeConnection.forInProcess());
        }
        return new CopilotClient(o);
    }

    static CopilotSession create(CopilotClient c, SdkProbe.Args a, SdkProbe.Turn t, String model, String selectedAgent)
            throws Exception {
        SessionConfig o = new SessionConfig()
                .setWorkingDirectory(a.repo.toString())
                .setOnPermissionRequest(SdkProbe.permissions(a))
                .setEnableSessionTelemetry(false)
                .setSkillDirectories(SdkProbe.dirs(a.skills))
                .setAgentDirectories(SdkProbe.dirs(a.agents))
                .setInstructionDirectories(SdkProbe.dirs(a.instructions))
                .setOnEvent(ev -> SdkProbe.onEvent(t, ev));
        if (model != null) {
            o.setModel(model);
        }
        if (selectedAgent != null) {
            o.setAgent(selectedAgent);
        }
        if (!a.plugins.isEmpty()) {
            o.setPluginDirectories(strings(a.plugins));
        }
        return SdkProbe.await(c.createSession(o), 120);
    }

    static CopilotSession resume(CopilotClient c, SdkProbe.Args a, SdkProbe.Turn t, String id, boolean supply)
            throws Exception {
        ResumeSessionConfig r = new ResumeSessionConfig()
                .setOnPermissionRequest(SdkProbe.permissions(a))
                .setEnableSessionTelemetry(false)
                .setOnEvent(ev -> SdkProbe.onEvent(t, ev));
        if (supply) {
            r.setWorkingDirectory(a.repo.toString())
                    .setSkillDirectories(SdkProbe.dirs(a.skills))
                    .setAgentDirectories(SdkProbe.dirs(a.agents))
                    .setInstructionDirectories(SdkProbe.dirs(a.instructions));
            if (!a.plugins.isEmpty()) {
                r.setPluginDirectories(strings(a.plugins));
            }
        }
        return SdkProbe.await(c.resumeSession(id, r), 120);
    }

    /** One row per model: id, name, vendor, policy (as JSON). */
    static List<String[]> models(CopilotClient c) throws Exception {
        List<String[]> rows = new ArrayList<>();
        for (var m : SdkProbe.await(c.listModels(), 90)) {
            rows.add(new String[]{m.getId(), m.getName(), "n/a", SdkProbe.json(m.getPolicy(), 80)});
        }
        return rows;
    }

    /** Same as the current SDK's adapter: session.commands.list, then invoke. Returns the prompt to send, or null. */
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

    static Object skillsDiagnostics(CopilotSession s) {
        return "(not in the legacy SDK)";
    }

    private static List<String> strings(List<Path> paths) {
        return paths.stream().map(Path::toString).collect(Collectors.toList());
    }
}
