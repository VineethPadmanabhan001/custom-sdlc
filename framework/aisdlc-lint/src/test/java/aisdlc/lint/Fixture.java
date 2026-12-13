package aisdlc.lint;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** Builds small kits in a temp folder for the lint tests. */
final class Fixture {

    private Fixture() {
    }

    static void write(Path file, String text) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, text, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static String skill(String name) {
        return "---\nname: " + name + "\ndescription: Does " + name + ". Type /kit:" + name + ".\n"
                + "disable-model-invocation: true\n---\nSteps for " + name + ". See [the reference](references/a.md).\n";
    }

    static String agent(String name) {
        return "---\nname: " + name + "\ndescription: Works only from an aisdlc brief, for tests. Never pick it for a normal request.\n"
                + "model: claude-sonnet-5.5\ninclude-custom-instructions: true\ntools: [\"view\", \"glob\", \"edit\"]\n---\nYou are " + name + ".\n";
    }

    /** A plugin folder that lints clean: one skill {@code foo}, one agent {@code bar}. */
    static Path plugin(Path dir, String pluginName) {
        write(dir.resolve("plugin.json"), "{ \"name\": \"" + pluginName + "\", \"version\": \"0.1.0\" }\n");
        write(dir.resolve("skills/foo/SKILL.md"), skill("foo"));
        write(dir.resolve("skills/foo/references/a.md"), "A reference file.\n");
        write(dir.resolve("agents/bar.agent.md"), agent("bar"));
        return dir;
    }

    /** A team kit that lints clean as a team kit: {@code team.yaml} and {@code plugin/}. */
    static Path teamKit(Path dir) {
        write(dir.resolve("team.yaml"), "branches:\n  prefix: team\n");
        plugin(dir.resolve("plugin"), "team-x");
        return dir;
    }

    /** A stand-in platform plugin with the names {@code plan} (skill) and {@code planner} (agent). */
    static Path platformPlugin(Path dir) {
        write(dir.resolve("plugin.json"), "{ \"name\": \"aisdlc\" }\n");
        write(dir.resolve("skills/plan/SKILL.md"), skill("plan"));
        write(dir.resolve("skills/plan/references/a.md"), "x\n");
        write(dir.resolve("agents/planner.agent.md"), agent("planner"));
        return dir;
    }

    static LintOptions team(Path platformPlugin) {
        return LintOptions.defaults().asTeam(platformPlugin);
    }

    static String lines(int n) {
        return IntStream.rangeClosed(1, n).mapToObj(i -> "line " + i).collect(Collectors.joining("\n")) + "\n";
    }

    /** Front matter lines plus filler so the whole file has {@code total} lines. */
    static String padded(String file, int total) {
        long have = file.chars().filter(c -> c == '\n').count();
        StringBuilder sb = new StringBuilder(file);
        for (long i = have; i < total; i++) {
            // short paragraphs, so the filler breaks only the budget, not the writing rules (A-29)
            sb.append(i % 2 == 0 ? "Filler.\n" : "\n");
        }
        return sb.toString();
    }

    static List<String> codes(LintResult r) {
        return r.failures().stream().map(LintFinding::code).distinct().toList();
    }
}
