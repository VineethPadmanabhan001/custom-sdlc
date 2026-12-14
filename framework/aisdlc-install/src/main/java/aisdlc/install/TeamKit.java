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
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The team kit (DD-16, N-16): cloned with git from the developer's own sign-in, held at the highest release tag, and
 * linted before it is used. Git runs through the {@link ProcessRunner}, so a test clones from a local bare repo.
 */
final class TeamKit {

    static final Pattern NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_-]*");
    private static final Duration CLONE_TIMEOUT = Duration.ofMinutes(10);
    private static final Duration GIT_TIMEOUT = Duration.ofMinutes(3);

    /** A kit that is checked out and passed lint. */
    record Ready(Path dir, String tag, String commit, String pluginName, Path pluginSource, boolean cloned) { }

    private final InstallEnvironment env;

    TeamKit(InstallEnvironment env) {
        this.env = env;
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
     * as a team kit. A kit that fails lint stops setup (exit 1); one this call cloned is removed again.
     */
    Ready prepare(String team, String url, Path platformPlugin, LintOptions lintLimits) {
        Path dir = dirOf(env, team);
        boolean cloned = false;
        if (Files.isDirectory(dir.resolve(".git"))) {
            Path git = dir;
            ProcessRunner.Result fetch = git(git, GIT_TIMEOUT, "fetch", "--tags", "--force", "--quiet", "origin");
            if (!fetch.ok()) {
                env.say("WARN  could not fetch the team kit's tags (" + tail(fetch) + "); using the tags already here");
            }
        } else {
            if (Files.exists(dir) && !isEmptyDir(dir)) {
                throw AisdlcException.refused("the team kit folder exists and is not a git clone: " + dir);
            }
            try {
                Files.createDirectories(dir.getParent());
            } catch (IOException e) {
                throw AisdlcException.internal("cannot create " + dir.getParent() + ": " + e.getMessage(), e);
            }
            ProcessRunner.Result r = git(dir.getParent(), CLONE_TIMEOUT, "clone", "--quiet", url, dir.toString());
            if (!r.ok()) {
                throw AisdlcException.refused("git clone of the team kit failed: " + tail(r)
                        + ". Check the address and your git sign-in.");
            }
            cloned = true;
        }
        Position before = cloned ? null : position(dir);
        try {
            SemVer tag = highestTag(dir);
            checkout(dir, tag.tag());
            LintResult lint = lint(dir, platformPlugin, lintLimits);
            if (!lint.ok()) {
                throw AisdlcException.checkFailed("the team kit " + team + " (" + tag.tag() + ") fails lint-kit:\n"
                        + describe(lint) + "\nSetup stopped. Fix the kit and tag a new release.");
            }
            String commit = head(dir);
            KitLayout layout = KitLayout.of(dir);
            return new Ready(dir, tag.tag(), commit, pluginName(layout), layout.pluginRoot(), cloned);
        } catch (RuntimeException e) {
            // on every failure path: a kit this call cloned is removed, one that was here goes back to where it was (A24)
            if (cloned && Files.isDirectory(dir)) {
                Dirs.deleteRecursively(dir);
            } else if (before != null) {
                restore(dir, before);
            }
            throw e;
        }
    }

    /** Where a kit's work tree stands: the branch it is on, or else the commit of its detached head. */
    private record Position(String branch, String commit) { }

    private Position position(Path dir) {
        ProcessRunner.Result branch = git(dir, GIT_TIMEOUT, "symbolic-ref", "--quiet", "--short", "HEAD");
        return new Position(branch.ok() && !branch.out().isBlank() ? branch.out().strip() : null, head(dir));
    }

    /** Puts the kit back where it was; a failure to do so is a warning, the original error is the one to report. */
    private void restore(Path dir, Position was) {
        String target = was.branch() != null ? was.branch() : was.commit();
        if (target == null) {
            return;
        }
        ProcessRunner.Result r = git(dir, GIT_TIMEOUT, "-c", "advice.detachedHead=false", "checkout", "--quiet", target);
        if (!r.ok()) {
            env.say("WARN  could not put the team kit back where it was (" + tail(r) + "); check " + dir);
        }
    }

    /**
     * Moves an installed kit to its newest release tag (update, step 7). A kit that fails lint goes back to its old tag
     * and the result is null (the caller warns).
     */
    Ready moveToLatest(Path dir, String oldTag, Path platformPlugin, LintOptions lintLimits, List<String> warnings) {
        ProcessRunner.Result fetch = git(dir, GIT_TIMEOUT, "fetch", "--tags", "--force", "--quiet", "origin");
        if (!fetch.ok()) {
            warnings.add("could not fetch the team kit's tags (" + tail(fetch) + "); the kit stays on " + oldTag);
            return null;
        }
        SemVer latest;
        try {
            latest = highestTag(dir);
        } catch (AisdlcException e) {
            warnings.add(e.getMessage() + "; the kit stays on " + oldTag);
            return null;
        }
        Position before = position(dir);
        try {
            if (!latest.tag().equals(oldTag)) {
                checkout(dir, latest.tag());
            }
            LintResult lint = lint(dir, platformPlugin, lintLimits);
            if (!lint.ok()) {
                restore(dir, before);
                warnings.add("the team kit at " + latest.tag() + " fails lint-kit, so it stays on " + oldTag + ":\n" + describe(lint));
                return null;
            }
            KitLayout layout = KitLayout.of(dir);
            return new Ready(dir, latest.tag(), head(dir), pluginName(layout), layout.pluginRoot(), false);
        } catch (RuntimeException e) {
            restore(dir, before);
            throw e;
        }
    }

    private SemVer highestTag(Path dir) {
        ProcessRunner.Result r = git(dir, GIT_TIMEOUT, "tag", "--list");
        if (!r.ok()) {
            throw AisdlcException.refused("cannot list the team kit's tags: " + tail(r));
        }
        List<String> tags = new ArrayList<>();
        for (String line : r.out().split("\n")) {
            if (!line.isBlank()) {
                tags.add(line.strip());
            }
        }
        return SemVer.highestRelease(tags).orElseThrow(() -> AisdlcException.refused(
                "the team kit has no release tag (a semantic version such as v1.0.0); ask its owner to tag a release"));
    }

    private void checkout(Path dir, String tag) {
        ProcessRunner.Result r = git(dir, GIT_TIMEOUT, "-c", "advice.detachedHead=false", "checkout", "--quiet",
                "refs/tags/" + tag);
        if (!r.ok()) {
            throw AisdlcException.refused("cannot check out the team kit's tag " + tag + ": " + tail(r));
        }
    }

    private String head(Path dir) {
        ProcessRunner.Result r = git(dir, GIT_TIMEOUT, "rev-parse", "HEAD");
        return r.ok() ? r.out().strip() : null;
    }

    private LintResult lint(Path dir, Path platformPlugin, LintOptions limits) {
        LintOptions options = new LintOptions(true, limits.maxSkillLines(), limits.maxAgentLines(), platformPlugin);
        return new KitLinter().lint(dir, options);
    }

    private static String describe(LintResult lint) {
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

    private ProcessRunner.Result git(Path workDir, Duration timeout, String... args) {
        List<String> cmd = new ArrayList<>();
        cmd.add("git");
        cmd.addAll(List.of(args));
        return env.runner().run(ProcessRunner.Request.of(cmd, workDir, timeout));
    }

    private static String tail(ProcessRunner.Result r) {
        if (r.notStarted()) {
            return "cannot start git: " + r.startError();
        }
        if (r.timedOut()) {
            return "timed out";
        }
        String[] lines = r.out().strip().split("\n");
        return lines.length == 0 ? "exit " + r.exitCode() : lines[lines.length - 1].strip();
    }

    private static boolean isEmptyDir(Path dir) {
        try (var s = Files.list(dir)) {
            return s.findAny().isEmpty();
        } catch (IOException e) {
            return false;
        }
    }
}
