package aisdlc.evals.sdk;

import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import aisdlc.core.ProcessRunner;
import aisdlc.core.TextFiles;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * What a grilling eval run keeps of its workspace, in {@code <out>/run/}, for both routes (the CLI script calls the
 * {@code snapshot} command; {@code sdk-run} calls this itself). The parity comparator (12.3) reads it:
 *
 * <ul>
 *   <li>{@code questions.json}, {@code questions.md}, {@code findings.json} of the feature folder (the grader's inputs);</li>
 *   <li>{@code state.json}: the feature's state file, whose history holds each step issued and reported;</li>
 *   <li>{@code brief.md}: the brief of the first agent step the history shows;</li>
 *   <li>{@code tools.jsonl}: the file guard's record of each tool call ({@code .aisdlc/local/activity/tools.jsonl}), when there is one;</li>
 *   <li>{@code workspace.txt}: the workspace's absolute path, which the brief comparison replaces;</li>
 *   <li>{@code git-status.txt}.</li>
 * </ul>
 * A file the workspace does not have is left out.
 */
public final class RunSnapshot {

    private RunSnapshot() {
    }

    /**
     * Copies the files.
     *
     * @return the names of the files written
     */
    public static List<String> take(Path workspace, String feature, Path to, ProcessRunner runner) {
        Path ws = workspace.toAbsolutePath().normalize();
        Paths paths = new Paths(ws);
        Path featureDir = paths.featureDir(feature);
        List<String> written = new ArrayList<>();
        try {
            Files.createDirectories(to);
            for (String name : new String[] {"questions.json", "questions.md", "findings.json"}) {
                copy(featureDir.resolve(name), to.resolve(name), written);
            }
            Path state = paths.stateFile(feature);
            copy(state, to.resolve("state.json"), written);
            if (Files.isRegularFile(state)) {
                String brief = firstAgentBrief(Json.readTree(state));
                if (brief != null) {
                    Path b = ws.resolve(brief).normalize();
                    if (b.startsWith(ws)) {
                        copy(b, to.resolve("brief.md"), written);
                    }
                }
            }
            copy(paths.localDir().resolve("activity").resolve("tools.jsonl"), to.resolve("tools.jsonl"), written);
            TextFiles.write(to.resolve("workspace.txt"), ws + "\n");
            written.add("workspace.txt");
            if (runner != null) {
                ProcessRunner.Result r = runner.run(ProcessRunner.Request.of(
                        List.of("git", "-C", ws.toString(), "status", "--porcelain"), ws, Duration.ofMinutes(1)));
                TextFiles.write(to.resolve("git-status.txt"), r.ok() ? r.out() : "(git status failed: " + r.exitCode() + ")\n");
                written.add("git-status.txt");
            }
        } catch (IOException e) {
            throw AisdlcException.internal("cannot write " + to + ": " + e.getMessage(), e);
        }
        return written;
    }

    private static void copy(Path from, Path to, List<String> written) throws IOException {
        if (Files.isRegularFile(from)) {
            Files.copy(from, to, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            written.add(to.getFileName().toString());
        }
    }

    /** The repo-relative brief of the first {@code step.issued} event of kind {@code agent}, or null. */
    static String firstAgentBrief(JsonNode state) {
        for (JsonNode h : state.path("history")) {
            if ("step.issued".equals(h.path("event").asText()) && "agent".equals(h.path("detail").path("kind").asText())) {
                String b = h.path("detail").path("brief").asText("");
                return b.isBlank() ? null : b;
            }
        }
        return null;
    }
}
