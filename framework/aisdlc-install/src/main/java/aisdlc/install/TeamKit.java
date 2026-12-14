package aisdlc.install;

import aisdlc.core.AisdlcException;
import aisdlc.core.Config;
import aisdlc.core.Json;
import aisdlc.core.ProcessRunner;
import aisdlc.lint.KitLayout;
import aisdlc.lint.KitLinter;
import aisdlc.lint.LintFinding;
import aisdlc.lint.LintOptions;
import aisdlc.lint.LintResult;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The team kit (DD-16, N-16): cloned with git from the developer's own sign-in, held at the highest release tag, and
 * linted before it is used. Git runs through the {@link ProcessRunner}, so a test clones from a local bare repo.
 */
final class TeamKit {

    static final Pattern NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_-]*");

    /**
     * A kit that is checked out and passed lint. {@code lint} is the kit's whole lint result: its warnings include the
     * structure and quality findings of its {@code knowledge/} folder, which setup and update print (design 14.4.7).
     */
    record Ready(Path dir, String tag, String commit, String pluginName, Path pluginSource, boolean cloned, LintResult lint) { }

    private final InstallEnvironment env;
    private final ReleaseRepo repo;

    TeamKit(InstallEnvironment env) {
        this.env = env;
        this.repo = new ReleaseRepo(env, "the team kit");
    }

    static Path dirOf(InstallEnvironment env, String team) {
        return env.userProfile().resolve(".aisdlc").resolve("teams").resolve(team);
    }

    static void requireValidName(String team) {
        if (team == null || !NAME.matcher(team).matches()) {
            throw AisdlcException.usage("not a usable team name: '" + team + "' (letters, digits, - and _ only)");
        }
    }

    /**
     * Clones the kit if it is not there yet (else fetches its tags), checks out the highest release tag and lints it
     * as a team kit. A kit that fails lint stops setup (exit 1); one this call cloned is removed again. A safety rule
     * broken in the kit's {@code knowledge/} folder is a lint failure like the kit's other safety rules (N-16).
     */
    Ready prepare(String team, String url, Path platformPlugin, LintOptions lintLimits) {
        Path dir = dirOf(env, team);
        boolean cloned = false;
        if (ReleaseRepo.isClone(dir)) {
            ProcessRunner.Result fetch = repo.fetchTags(dir);
            if (!fetch.ok()) {
                env.say("WARN  could not fetch the team kit's tags (" + ReleaseRepo.tail(fetch) + "); using the tags already here");
            }
        } else {
            if (Files.exists(dir) && !ReleaseRepo.isEmptyDir(dir)) {
                throw AisdlcException.refused("the team kit folder exists and is not a git clone: " + dir);
            }
            ProcessRunner.Result r = repo.cloneInto(url, dir);
            if (!r.ok()) {
                throw AisdlcException.refused("git clone of the team kit failed: " + ReleaseRepo.tail(r)
                        + ". Check the address and your git sign-in.");
            }
            cloned = true;
        }
        ReleaseRepo.Position before = cloned ? null : repo.position(dir);
        try {
            SemVer tag = repo.highestTag(dir);
            repo.checkout(dir, tag.tag());
            LintResult lint = lint(dir, platformPlugin, lintLimits);
            if (!lint.ok()) {
                throw AisdlcException.checkFailed("the team kit " + team + " (" + tag.tag() + ") fails lint-kit:\n"
                        + describe(lint) + "\nSetup stopped. Fix the kit and tag a new release.");
            }
            String commit = repo.head(dir);
            KitLayout layout = KitLayout.of(dir);
            return new Ready(dir, tag.tag(), commit, pluginName(layout), layout.pluginRoot(), cloned, lint);
        } catch (RuntimeException e) {
            // on every failure path: a kit this call cloned is removed, one that was here goes back to where it was (A24)
            if (cloned && Files.isDirectory(dir)) {
                Dirs.deleteRecursively(dir);
            } else if (before != null) {
                repo.restore(dir, before);
            }
            throw e;
        }
    }

    /**
     * Moves an installed kit to its newest release tag (update, step 7). A kit that fails lint goes back to its old tag
     * and the result is null (the caller warns).
     */
    Ready moveToLatest(Path dir, String oldTag, Path platformPlugin, LintOptions lintLimits, List<String> warnings) {
        ProcessRunner.Result fetch = repo.fetchTags(dir);
        if (!fetch.ok()) {
            warnings.add("could not fetch the team kit's tags (" + ReleaseRepo.tail(fetch) + "); the kit stays on " + oldTag);
            return null;
        }
        SemVer latest;
        try {
            latest = repo.highestTag(dir);
        } catch (AisdlcException e) {
            warnings.add(e.getMessage() + "; the kit stays on " + oldTag);
            return null;
        }
        ReleaseRepo.Position before = repo.position(dir);
        try {
            if (!latest.tag().equals(oldTag)) {
                repo.checkout(dir, latest.tag());
            }
            LintResult lint = lint(dir, platformPlugin, lintLimits);
            if (!lint.ok()) {
                repo.restore(dir, before);
                warnings.add("the team kit at " + latest.tag() + " fails lint-kit, so it stays on " + oldTag + ":\n" + describe(lint));
                return null;
            }
            KitLayout layout = KitLayout.of(dir);
            return new Ready(dir, latest.tag(), repo.head(dir), pluginName(layout), layout.pluginRoot(), false, lint);
        } catch (RuntimeException e) {
            repo.restore(dir, before);
            throw e;
        }
    }

    private LintResult lint(Path dir, Path platformPlugin, LintOptions limits) {
        LintOptions options = new LintOptions(true, limits.maxSkillLines(), limits.maxAgentLines(), platformPlugin);
        return new KitLinter().lint(dir, options);
    }

    static String describe(LintResult lint) {
        StringBuilder sb = new StringBuilder();
        for (LintFinding f : lint.failures()) {
            sb.append("  FAIL ").append(f.code()).append("  ").append(f.file()).append(": ").append(f.message()).append('\n');
        }
        return sb.toString().stripTrailing();
    }

    /** The {@code name} in the kit's {@code plugin.json}. */
    private static String pluginName(KitLayout layout) {
        Path file = layout.pluginRoot().resolve("plugin.json");
        JsonNode node = Json.readTree(file);
        JsonNode name = node.get("name");
        if (name == null || !name.isTextual() || name.asText().isBlank()) {
            throw AisdlcException.checkFailed("the team kit's plugin.json has no name");
        }
        if (!aisdlc.lint.PluginNames.isValid(name.asText())) {
            throw AisdlcException.checkFailed("the team kit's plugin name '" + name.asText() + "' is not usable: "
                    + aisdlc.lint.PluginNames.rule());
        }
        return name.asText();
    }

    /** The lint limits from the configuration ({@code lint.maxLines.*}). */
    static LintOptions limits(Config config) {
        return new LintOptions(true, config.getInt("lint.maxLines.skill", LintOptions.DEFAULT_MAX_SKILL_LINES),
                config.getInt("lint.maxLines.agent", LintOptions.DEFAULT_MAX_AGENT_LINES), null);
    }
}
