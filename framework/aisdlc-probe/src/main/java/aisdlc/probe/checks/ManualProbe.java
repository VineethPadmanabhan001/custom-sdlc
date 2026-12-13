package aisdlc.probe.checks;

import aisdlc.probe.Mode;
import aisdlc.probe.Outcome;
import aisdlc.probe.ProbeContext;
import java.util.List;

/**
 * A probe that does nothing but say what a person has to do (checks 6, 12 and 15 are {@code manual}; check 9 is
 * {@code ui}; check 11 is {@code info}). The runner prints the steps and writes {@code notes.md} for the answers.
 */
final class ManualProbe extends BaseProbe {

    private final String summary;
    private final List<String> steps;

    ManualProbe(String id, String title, Mode mode, String summary, List<String> steps) {
        super(id, title, mode);
        this.summary = summary;
        this.steps = steps;
    }

    @Override
    public Outcome run(ProbeContext ctx) {
        return mode() == Mode.MANUAL ? Outcome.manual(summary, steps) : Outcome.info(summary, steps);
    }

    // ---- the five that are only steps ----

    static ManualProbe hooksScoped() {
        return new ManualProbe("6", "Scoped to the workflow: hooks, and normal sessions elsewhere unchanged", Mode.MANUAL,
                "needs a person at the terminal: the folder-trust prompt, and what a normal session looks like with the plugin installed",
                List.of(
                        "In a git repo that has nothing of aisdlc in it, start `copilot --no-auto-update`. Type `hello`: expect a plain greeting,"
                                + " with no aisdlc skill or agent picked.",
                        "In the same session type `/skills list` and `/agent`: are the aisdlc skills and agents listed under the aisdlc: prefix?"
                                + " Write the names only.",
                        "Ask: `Run exactly this shell command: git status`. Does it prompt? (Read-only git needed no prompt on the laptop.)",
                        "In a repo where `aisdlc start` put the guards (.github/copilot/settings.local.json), start copilot: write the exact"
                                + " words of the folder-trust prompt and its choices. Do the guards load only after you trust the folder?",
                        "In that repo, is a normal commit still allowed when no aisdlc run is open?"));
    }

    static ManualProbe permissionPrompts() {
        return new ManualProbe("15", "Permission prompts inside a subagent", Mode.MANUAL,
                "needs a person at the terminal: what the developer sees when a subagent runs a command that is not allowed",
                List.of(
                        "Start `copilot --no-auto-update` (not allow-all) in a scratch repo. Ask: `Use the general-purpose agent as a subagent to run"
                                + " this shell command: java -version`.",
                        "Write down what you see: a prompt, a refusal, or nothing. Does the prompt name the agent?",
                        "Run it again and answer No; then again and answer Yes once. Note what the agent reports each time.",
                        "Start `copilot --allow-all --no-auto-update` and repeat once: does it run without a prompt? That separates \"refused\""
                                + " from \"only works with allow-all\".",
                        "Outcome to note: the prompt reaches you (the design stands), the call is refused (step answers stop), or it works"
                                + " only with allow-all (human-only commands move to a terminal or the UI)."));
    }

    static ManualProbe adoHandSteps() {
        return new ManualProbe("12", "The hand PR steps against the real ADO", Mode.MANUAL,
                "needs a throwaway ADO repo and your own sign-in; the list is in spike/ado/README.md",
                List.of(
                        "In a throwaway ADO repo (one where you may create branches and PRs), make a branch with one small commit and run"
                                + " `git push -u origin <branch>`. Does it work with your existing sign-in, without a prompt?",
                        "Open the prefilled \"create pull request\" link of the PR stub. Does it open with both branches set?",
                        "Merge a PR with the default merge message. Does the message begin \"Merged PR <id>:\"?",
                        "Stack a second PR on the first, merge the first and delete its source branch. What happens to the PR above it?",
                        "Squash-merge a PR whose description holds the AI marker. Does the squash commit keep the description and the marker?"));
    }

    static ManualProbe uiLater() {
        return new ManualProbe("9", "The SDK loads the same folders as the CLI (slice 1c)", Mode.UI,
                "the UI is slice 1c; its probes will check these, nothing runs now",
                List.of(
                        "Does the SDK load the same plugin, skill, agent and instruction folders as the CLI, and behave the same on a test skill?",
                        "Do its events carry the model and the tokens per session?",
                        "Does a cold resume need the options supplied again?",
                        "Check 1 on the SDK side: does it reuse the CLI's sign-in and work through the proxy and the custom CA?"
                                + " (Check 1 here shows only the protocol.)"));
    }

    static ManualProbe evalOnly() {
        return new ManualProbe("11", "Repo hooks run in -p mode (evals only)", Mode.INFO,
                "this matters only to the CLI evals, which run on the build machine; nothing to do on the target",
                List.of("Laptop check 11 settled it for CLI 1.0.96: repo hooks run in -p mode when GITHUB_COPILOT_PROMPT_MODE_REPO_HOOKS is set.",
                        "If you want to know whether --trust-folder exists on this CLI, run `copilot --help` and look for it (VDI notes B1)."));
    }

}
