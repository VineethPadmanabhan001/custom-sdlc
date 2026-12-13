package aisdlc.install;

import aisdlc.core.Json;
import aisdlc.core.ProcessRunner;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * The tests' process runner. The Copilot CLI ({@code copilot}), Maven ({@code mvn}), the Maven wrapper and PowerShell are
 * fakes that record their calls; git is real (the team kit is cloned from a local bare repo).
 */
final class FakeRunner implements ProcessRunner {

    final List<List<String>> copilotCalls = new ArrayList<>();
    final List<List<String>> mvnCalls = new ArrayList<>();
    final List<List<String>> otherCalls = new ArrayList<>();
    final Set<String> installed = new LinkedHashSet<>();
    final List<Path> installedFolders = new ArrayList<>();
    boolean failInstall;
    String installWarning;
    /** Appended to the {@code plugin list} output. */
    String listExtra = "";
    String versionOutput = "GitHub Copilot CLI 1.0.96.";
    boolean copilotMissing;
    String wrapperOutput = "Apache Maven 3.9.9\nMaven home: C:\\tools\\maven\nJava version: 25.0.1, vendor: Test\n";
    int wrapperExit = 0;
    java.util.Map<String, String> wrapperEnv = new java.util.HashMap<>();
    /** What {@code mvn} does; null: exit 1. */
    Function<Request, Result> mvn;
    private final ProcessRunner real = ProcessRunner.system();

    @Override
    public Result run(Request r) {
        List<String> c = r.command();
        String first = c.get(0);
        if (first.equals("copilot") || java.nio.file.Path.of(first).getFileName().toString().matches("copilot(\\.exe|\\.cmd)?")) {
            synchronized (copilotCalls) {
                copilotCalls.add(c);
            }
            return copilot(c);
        }
        if (java.nio.file.Path.of(first).getFileName().toString().matches("mvn(\\.exe|\\.cmd)?")) {
            mvnCalls.add(c);
            return mvn != null ? mvn.apply(r) : Result.of(1, "no mvn in this test");
        }
        if (c.stream().anyMatch(s -> s.endsWith("mvnw.cmd") || s.endsWith("mvnw"))) {
            otherCalls.add(c);
            wrapperEnv = r.env();
            return Result.of(wrapperExit, wrapperOutput);
        }
        if (first.equals("git")) {
            return real.run(r);
        }
        otherCalls.add(c);
        return Result.of(1, "unexpected command in a test: " + c);
    }

    private Result copilot(List<String> c) {
        if (copilotMissing) {
            return Result.notStarted("copilot is not here");
        }
        // copilot --no-auto-update <args...>
        List<String> a = c.subList(2, c.size());
        if (!c.get(1).equals("--no-auto-update")) {
            return Result.of(2, "the CLI must be started with --no-auto-update");
        }
        if (a.equals(List.of("--version"))) {
            return Result.success(versionOutput);
        }
        if (a.size() == 3 && a.get(0).equals("plugin") && a.get(1).equals("install")) {
            Path folder = Path.of(a.get(2));
            String warning = installWarning == null ? "" : installWarning + "\n";
            if (failInstall) {
                return Result.of(1, warning + "Error: could not install");
            }
            if (!Files.isRegularFile(folder.resolve("plugin.json"))) {
                return Result.of(1, "Error: no plugin.json in " + folder);
            }
            try {
                JsonNode n = Json.readTree(folder.resolve("plugin.json"));
                installed.add(n.get("name").asText());
                installedFolders.add(folder);
            } catch (RuntimeException e) {
                return Result.of(1, "Error: " + e.getMessage());
            }
            return Result.success(warning + "Plugin installed.");
        }
        if (a.size() == 3 && a.get(0).equals("plugin") && a.get(1).equals("uninstall")) {
            return installed.remove(a.get(2)) ? Result.success("Plugin uninstalled.") : Result.of(1, "Error: plugin not installed");
        }
        if (a.equals(List.of("plugin", "list"))) {
            StringBuilder sb = new StringBuilder("Installed plugins:\n");
            for (String n : installed) {
                sb.append("  ").append(n).append(" (direct)\n");
            }
            return Result.success(sb + listExtra);
        }
        return Result.of(2, "unexpected copilot call " + a);
    }

    /** The calls that are {@code plugin install} or {@code plugin uninstall}, as text. */
    List<String> pluginCalls() {
        List<String> out = new ArrayList<>();
        for (List<String> c : copilotCalls) {
            if (c.size() > 3 && c.get(2).equals("plugin") && !c.get(3).equals("list")) {
                out.add(c.get(3) + " " + c.get(4));
            }
        }
        return out;
    }

    static void touch(Path file, String text) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, text);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
