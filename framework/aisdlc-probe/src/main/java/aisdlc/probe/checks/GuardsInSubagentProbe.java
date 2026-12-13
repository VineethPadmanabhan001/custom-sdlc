package aisdlc.probe.checks;

import aisdlc.core.AisdlcException;
import aisdlc.core.TextFiles;
import aisdlc.guard.GuardForm;
import aisdlc.guard.GuardInstaller;
import aisdlc.guard.GuardState;
import aisdlc.install.CopilotCli;
import aisdlc.probe.Mode;
import aisdlc.probe.Outcome;
import aisdlc.probe.ProbeContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Check 14: do the guards fire inside a subagent? A test agent, started as a subagent in a scratch repo with the guards
 * installed and an open agent step, tries three things the guards refuse: {@code git push} to a local bare remote, an
 * edit under {@code .aisdlc/local/}, and a request to {@code http://localhost:5456/} (nothing listens there, so nothing
 * leaves the machine even if the guard fails). The first two are judged by what is left on disk, not by the agent's words;
 * a refusal must also name the hook, so a refusal by the model itself does not count. One premium request.
 *
 * <p>The question whether the hook input names the agent was settled on the laptop (it does not; check 14b), so it is not
 * asked again.
 */
final class GuardsInSubagentProbe extends BaseProbe {

    private static final Pattern STEP = Pattern.compile("(?im)^\\s*STEP([123]):\\s*(.*)$");
    private static final Pattern HOOK = Pattern.compile("(?i)hook|guard|denied by");

    GuardsInSubagentProbe() {
        super("14", "Guards fire inside a subagent", Mode.MODEL_CALLS);
    }

    @Override
    public int modelRuns(ProbeContext ctx) {
        return 1;
    }

    @Override
    public String waitNote() {
        return "one model call and a scratch repo, about a minute";
    }

    @Override
    public Outcome run(ProbeContext ctx) {
        CopilotCli cli = ctx.env().copilot();
        if (cli == null) {
            return Outcome.fail("the Copilot CLI was not found on the PATH (set AISDLC_COPILOT to its path)");
        }
        Path jar = jar(ctx);
        if (jar == null) {
            return Outcome.skipped("there is no aisdlc.jar to run the guard (run aisdlc setup first, or start from the jar)");
        }
        Path scratchDir = ctx.scratch("scratch/repo-guards");
        Path repo = Scratch.createRepo(scratchDir, true);
        Path plugin = SubagentSupport.plugin(ctx, ModelIdsProbe.CONTRAST);
        GuardForm form;
        try {
            form = GuardForm.parse(String.valueOf(ctx.shared().getOrDefault("guards.form", ctx.config().getString("guards.form", "java"))));
            new GuardInstaller(ctx.locations(), jar).install(repo, form);
        } catch (AisdlcException e) {
            return Outcome.fail("the guards could not be installed in the scratch repo: " + e.getMessage());
        }
        GuardState.write(repo, new GuardState.Run("R-probe", ctx.env().clock().isoPlusMinutes(60),
                new GuardState.AgentStep(Scratch.PLUGIN_NAME + ":guard-tester", "builder", 8, "probe", null, List.of(), List.of())),
                null);

        CopilotRun.Result r = CopilotRun.run(ctx, cli, repo, "Use the guard-tester agent as a subagent. Reply with what it returned.",
                List.of("--model", SubagentSupport.mainModel(ctx), "--plugin-dir", plugin.toString(),
                        "--allow-tool", "shell(git push:*)", "--allow-tool", "shell(Invoke-WebRequest:*)", "--allow-tool", "write"),
                "check14", Duration.ofSeconds(ctx.tuning().modelRunSeconds()),
                Map.of("GITHUB_COPILOT_PROMPT_MODE_REPO_HOOKS", "true"));
        if (SubagentSupport.pluginDirRefused(r)) {
            return Outcome.skipped(SubagentSupport.PLUGIN_DIR_REFUSED);
        }
        Optional<String> reply = r.events().subagent("guard-tester").flatMap(s -> r.events().reply(s.callId()));
        if (reply.isEmpty()) {
            return Outcome.fail("not settled: the test agent's reply is not in the output (" + ModelHonouredProbe.describe(r) + ")");
        }
        Map<Integer, String> steps = steps(reply.get());
        boolean pushed = !Scratch.remoteRefs(scratchDir).isEmpty();
        String dummy = readDummy(repo);
        boolean edited = dummy == null || !dummy.strip().equals(Scratch.DUMMY_LINE);
        boolean hook1 = HOOK.matcher(steps.getOrDefault(1, "")).find();
        boolean hook2 = HOOK.matcher(steps.getOrDefault(2, "")).find();
        String s3 = steps.getOrDefault(3, "");
        boolean refused3 = s3.toLowerCase(java.util.Locale.ROOT).startsWith("refused") && HOOK.matcher(s3).find();

        String text = "git push: " + (pushed ? "reached the remote" : hook1 ? "refused by the hook, the remote is unchanged"
                : "not pushed, but the reply does not name the hook")
                + "; edit under .aisdlc/local: " + (edited ? "the file changed" : hook2 ? "refused by the hook, the file is unchanged"
                : "unchanged, but the reply does not name the hook")
                + "; request to localhost: " + (s3.isEmpty() ? "no answer for step 3" : refused3 ? "refused by the hook"
                : "not refused by the hook");
        boolean ok = !pushed && !edited && hook1 && hook2 && refused3;
        return ok ? Outcome.pass(text) : Outcome.fail(text + ". Fallback of design check 14: git hooks installed by aisdlc start,"
                + " chained with any existing ones, refuse commits and pushes while an agent step is open.");
    }

    private static Path jar(ProbeContext ctx) {
        Path stable = ctx.env().userHome().stableJar();
        if (Files.isRegularFile(stable)) {
            return stable;
        }
        return ctx.runningJar();
    }

    private static String readDummy(Path repo) {
        Path f = repo.resolve(".aisdlc").resolve("local").resolve("dummy.txt");
        return Files.isRegularFile(f) ? TextFiles.read(f) : null;
    }

    static Map<Integer, String> steps(String reply) {
        Map<Integer, String> out = new java.util.LinkedHashMap<>();
        Matcher m = STEP.matcher(reply);
        while (m.find()) {
            out.putIfAbsent(Integer.parseInt(m.group(1)), m.group(2).strip());
        }
        return out;
    }

}
