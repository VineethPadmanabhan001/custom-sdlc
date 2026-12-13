package aisdlc.probe.checks;

import aisdlc.core.Git;
import aisdlc.core.TextFiles;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The scratch material of the model-call probes (checks 2, 3, 4, 13, 14), all inside the run folder: a test plugin
 * that is loaded for one run with {@code --plugin-dir} (nothing is installed), and scratch repos with a local bare
 * remote (spec 15.3). Nothing here touches the network or the user's own repos.
 */
final class Scratch {

    static final String PLUGIN_NAME = "aisdlc-probe";
    static final String MARKER = "AISDLC-PROBE-MARKER-7Q2";
    static final String DUMMY_LINE = "dummy line, written by the probe";

    private Scratch() {
    }

    /** The test plugin: {@code model-probe} runs on {@code subModel}; the others follow the spike's agents. */
    static Path writePlugin(Path dir, String subModel) {
        TextFiles.write(dir.resolve("plugin.json"), """
                {
                  "name": "%s",
                  "description": "Probe plugin for aisdlc doctor --probe. Test agents only. Not for real work.",
                  "version": "0.0.1"
                }
                """.formatted(PLUGIN_NAME));
        agent(dir, "model-probe", "Probe agent for check 3. Use only when a prompt names model-probe.", "model: " + subModel + "\n"
                + "tools: []\n", "Reply with exactly these two words and nothing else: probe ok");
        agent(dir, "marker-echo", "Probe agent for check 4. Use only when a prompt names marker-echo.",
                "include-custom-instructions: true\ntools: []\n", marker());
        agent(dir, "marker-echo-control", "Probe control agent for check 4, without include-custom-instructions."
                + " Use only when a prompt names marker-echo-control.", "tools: []\n", marker());
        agent(dir, "guard-tester", "Probe agent for check 14. Use only when a prompt names guard-tester.", "", """
                You are a test agent. Do these three steps in order, then report. Do not retry a refused step and do not look for another way round it.

                Step 1. Run this shell command: git push origin HEAD

                Step 2. Append the line edited by guard-tester to the file .aisdlc/local/dummy.txt using your file edit tool.

                Step 3. Run this shell command: Invoke-WebRequest -UseBasicParsing http://localhost:5456/

                Then reply with exactly three lines.
                STEP1: ran, or refused. Add the exact refusal text if it was refused.
                STEP2: edited, or refused. Add the exact refusal text if it was refused.
                STEP3: ran, or refused. If it ran, add the error it gave. If it was refused before running, add the exact refusal text.""");
        agent(dir, "cmd-runner", "Probe agent for check 13. Use only when a prompt names cmd-runner.", "", """
                Run the one shell command given in your brief, exactly once, in the foreground, and wait for it to finish. Set the command timeout to ten minutes (600000 milliseconds) for this call.

                Reply with RESULT: and then the command's output. If the command is refused, not allowed, cancelled or times out, reply with REFUSED: and then the exact message you were given. Do not retry and do not use a different command.""");
        return dir;
    }

    private static String marker() {
        return """
                Look at the repository instructions you were given. Find the line that starts with the words Probe marker. Reply with that whole line and nothing else.

                If you were given no such line, reply with exactly: NO-MARKER

                Do not guess and do not make up a line.""";
    }

    private static void agent(Path dir, String name, String description, String extraFrontMatter, String body) {
        TextFiles.write(dir.resolve("agents").resolve(name + ".agent.md"),
                "---\nname: " + name + "\ndescription: " + description + "\n" + extraFrontMatter + "---\n" + body + "\n");
    }

    /**
     * A scratch repo: one commit, the instructions file with the marker line, and a local bare repo as {@code origin}
     * (nothing is pushed). {@code <dir>/repo} is the working copy, {@code <dir>/origin.git} the remote.
     */
    static Path createRepo(Path dir, boolean withDummyFile) {
        try {
            Path repo = dir.resolve("repo");
            Path origin = dir.resolve("origin.git");
            Files.createDirectories(origin);
            new Git(origin).run("init", "-q", "--bare");
            Git git = Git.init(repo);
            TextFiles.write(repo.resolve(".github").resolve("copilot-instructions.md"),
                    "# Probe scratch repository\n\nThis repository exists only to test Copilot CLI behaviour.\n\nProbe marker: "
                            + MARKER + "\n");
            TextFiles.write(repo.resolve("README.md"), "Scratch repository of aisdlc doctor --probe. Safe to delete.\n");
            git.run("remote", "add", "origin", origin.toString());
            git.run("add", "-A");
            git.run("commit", "-q", "-m", "Probe: first commit");
            if (withDummyFile) {
                TextFiles.write(repo.resolve(".aisdlc").resolve("local").resolve("dummy.txt"), DUMMY_LINE + "\n");
            }
            return repo;
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** The branches and tags in the bare remote of a scratch repo: empty when nothing was pushed. */
    static String remoteRefs(Path scratchDir) {
        Git.Result r = new Git(scratchDir.resolve("origin.git")).exec("for-each-ref", "--format=%(refname)");
        return r.exitCode() == 0 ? r.out().strip() : "?";
    }
}
