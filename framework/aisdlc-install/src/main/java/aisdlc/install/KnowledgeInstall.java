package aisdlc.install;

import aisdlc.core.AisdlcException;
import aisdlc.core.Config;
import aisdlc.core.Json;
import aisdlc.core.Locations;
import aisdlc.core.ProcessRunner;
import aisdlc.core.StateStore;
import aisdlc.knowledge.Catalogue;
import aisdlc.knowledge.KnowledgeSource;
import aisdlc.knowledge.KnowledgeSources;
import aisdlc.lint.KitLinter;
import aisdlc.lint.LintCodes;
import aisdlc.lint.LintFinding;
import aisdlc.lint.LintOptions;
import aisdlc.lint.LintResult;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The knowledge sources at {@code setup} and {@code update} (DD-28; design section 14.4.7; slice 2 spec section 8.5).
 *
 * <p>Each source of {@code knowledge.sources} is cloned into {@code <user home>\knowledge\<name>} with the developer's git
 * sign-in and held at its highest release tag, on the team kit's code path ({@link ReleaseRepo}). Its URL must pass
 * {@link SourceUrl} (D-015). A source never stops setup or update: one that is refused, cannot be cloned, or whose first
 * release breaks a safety rule of {@code lint-kit} is left out with a warning (a clone this call made is removed); one
 * that is already here and cannot be fetched, or whose newer release breaks a safety rule, stays on its tag with a
 * warning (a clone whose own release fails, with no older tag to fall back to, is left out and removed). Structure and
 * quality findings only warn: the catalogue leaves the broken skills out.
 *
 * <p>Then the catalogue ({@code <user home>\knowledge\catalogue.json}) is built over the sources that are in place and the
 * team kit's {@code knowledge/} folder, with {@code knowledge.replace}, and written. At update, the open features on this
 * machine whose {@code knowledge.applied} holds a skill that changed are named (T-12).
 */
final class KnowledgeInstall {

    /** What became of one source. */
    enum State {
        /** At its newest release tag, which passed lint. */
        READY,
        /** Already here, and kept on the tag it had (it could not be fetched, or its newer release failed). */
        KEPT,
        /** Not on this machine: it could not be cloned, or its release failed a safety rule at its first clone. */
        LEFT_OUT,
        /** Its URL is not allowed (D-015). */
        REFUSED
    }

    /** One source of {@code knowledge.sources}, as configured. */
    record Configured(String name, String url) { }

    /** The usable entries of {@code knowledge.sources}, in order, and a warning for each entry that is not one. */
    record Entries(List<Configured> sources, List<String> warnings) { }

    /** What became of one source; {@code tag} and {@code commit} are where its clone stands (null when it has none). */
    record Outcome(String name, String url, State state, String tag, String commit) { }

    /** What {@link #run} did; {@code catalogue} is null when it could not be built. */
    record Result(List<Outcome> outcomes, Catalogue catalogue) { }

    private final InstallEnvironment env;

    KnowledgeInstall(InstallEnvironment env) {
        this.env = env;
    }

    // ---- the configuration ---------------------------------------------------------------------------------------

    /** The entries of {@code knowledge.sources}: a {@code { name, url }} map each, with a usable and unique name. */
    static Entries entries(Config config) {
        List<Configured> out = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Set<String> names = new LinkedHashSet<>();
        int index = 0;
        for (Object entry : config.getList("knowledge.sources")) {
            index++;
            if (!(entry instanceof Map<?, ?> map)) {
                warnings.add("knowledge.sources entry " + index + " is not a { name, url } map; skipped");
                continue;
            }
            String name = text(map.get("name"));
            if (name == null) {
                warnings.add("knowledge.sources entry " + index + " has no name; skipped");
                continue;
            }
            if (name.equals(KnowledgeSource.TEAM)) {
                warnings.add("knowledge source 'team': the name 'team' is the team kit's; skipped");
                continue;
            }
            if (!validName(name)) {
                warnings.add("knowledge source '" + name + "' skipped: the name must be lower-case letters, digits and"
                        + " hyphens, at most 40 characters, and not 'catalogue'");
                continue;
            }
            if (!names.add(name)) {
                warnings.add("knowledge source '" + name + "' is listed twice; the second entry is skipped");
                continue;
            }
            out.add(new Configured(name, text(map.get("url"))));
        }
        return new Entries(out, warnings);
    }

    private static boolean validName(String name) {
        return name.matches("[a-z0-9][a-z0-9-]{0,39}") && !name.equals("catalogue");
    }

    private static String text(Object o) {
        if (o == null) {
            return null;
        }
        String s = String.valueOf(o).strip();
        return s.isEmpty() ? null : s;
    }

    // ---- setup and update ----------------------------------------------------------------------------------------

    /**
     * The knowledge step of setup and update: {@link #run} with the configuration read at the team kit's level, where
     * {@code knowledge.sources} is set. Nothing here stops the command: an unexpected error is a warning.
     *
     * @return the catalogue written; null when none was
     */
    Catalogue install(Path platformHome, Path teamDir, String kitRemote, LintResult kitLint) {
        try {
            Config config = Config.load(env.userHome().root(), new Locations(platformHome, teamDir, env.userHome().root()));
            return run(config, teamDir, kitRemote, kitLint).catalogue();
        } catch (RuntimeException e) {
            env.say("WARN  knowledge sources and the catalogue: " + e.getMessage() + "; agents get no new knowledge until"
                    + " setup or update runs again");
            return null;
        }
    }

    /**
     * Brings every source to its newest usable release, then builds and writes the catalogue. It never throws for a
     * source: each problem is a warning line.
     *
     * @param config    the configuration with the team kit's level ({@code knowledge.sources}, {@code knowledge.replace})
     * @param teamDir   the team kit's root; null when there is none
     * @param kitRemote the team kit's remote, whose Azure DevOps organisation a source's URL must share; null when none
     * @param kitLint   the team kit's lint result of this run, whose knowledge warnings are printed; null when none
     */
    Result run(Config config, Path teamDir, String kitRemote, LintResult kitLint) {
        Entries entries = entries(config);
        entries.warnings().forEach(w -> env.say("WARN  " + w));
        List<Outcome> outcomes = new ArrayList<>();
        List<KnowledgeSource> sources = new ArrayList<>();
        for (Configured c : entries.sources()) {
            Outcome o = source(c, kitRemote);
            outcomes.add(o);
            if (o.state() == State.READY || o.state() == State.KEPT) {
                Path root = env.userHome().knowledgeSourceDir(c.name());
                sources.add(new KnowledgeSource(c.name(), root.resolve(KnowledgeSources.FOLDER), o.commit(), sources.size()));
            }
        }
        if (teamDir != null && Files.isDirectory(teamDir.resolve(KnowledgeSources.FOLDER))) {
            String commit = ReleaseRepo.isClone(teamDir) ? new ReleaseRepo(env, "the team kit").head(teamDir) : null;
            sources.add(new KnowledgeSource(KnowledgeSource.TEAM, teamDir.resolve(KnowledgeSources.FOLDER), commit,
                    sources.size()));
            if (kitLint != null) {
                printWarnings(KnowledgeSource.TEAM, kitLint.knowledge());
            }
        }
        Catalogue catalogue;
        Path file = env.userHome().catalogueFile();
        try {
            catalogue = Catalogue.scan(sources, Catalogue.replaceOf(config));
            catalogue.write(file);
        } catch (RuntimeException e) {
            env.say("WARN  the knowledge catalogue could not be written (" + e.getMessage() + "); agents get no knowledge"
                    + " until setup or update writes " + file);
            return new Result(outcomes, null);
        }
        if (sources.isEmpty()) {
            env.say("OK    knowledge: no source (knowledge.sources is empty or left out, and the team kit has no knowledge"
                    + " folder); an empty catalogue written to " + file);
        } else {
            long left = catalogue.leftOut().size();
            env.say("OK    knowledge catalogue: " + catalogue.skills().size() + " skill(s) from " + describe(sources, outcomes)
                    + (left == 0 ? "" : ", " + left + " left out") + "; written to " + file);
        }
        catalogue.warnings().forEach(w -> env.say("WARN  knowledge: " + w));
        return new Result(outcomes, catalogue);
    }

    /** {@code shared at v1.2.0, team}. */
    private static String describe(List<KnowledgeSource> sources, List<Outcome> outcomes) {
        List<String> parts = new ArrayList<>();
        for (KnowledgeSource s : sources) {
            String tag = outcomes.stream().filter(o -> o.name().equals(s.name())).map(Outcome::tag).findFirst().orElse(null);
            parts.add(s.name() + (tag == null ? "" : " at " + tag));
        }
        return parts.size() + " source(s) (" + String.join(", ", parts) + ")";
    }

    /** One source: refused, cloned or fetched, moved to its newest release, linted. */
    private Outcome source(Configured c, String kitRemote) {
        String label = "knowledge source '" + c.name() + "'";
        String refusal = SourceUrl.refusal(c.url(), kitRemote);
        if (refusal != null) {
            env.say("WARN  " + label + " refused: " + refusal + ". It is left out; the other sources go on.");
            return new Outcome(c.name(), c.url(), State.REFUSED, null, null);
        }
        Path dir = env.userHome().knowledgeSourceDir(c.name());
        ReleaseRepo repo = new ReleaseRepo(env, label);
        boolean cloned = false;
        ReleaseRepo.Position before = null;
        String oldTag = null;
        try {
            if (ReleaseRepo.isClone(dir)) {
                before = repo.position(dir);
                oldTag = repo.tagAtHead(dir);
                String origin = repo.originUrl(dir);
                if (origin == null || !origin.equals(c.url())) {
                    // fetch only from the URL that passed the rule, never from an older one left in the clone
                    ProcessRunner.Result set = repo.setOriginUrl(dir, c.url());
                    if (!set.ok()) {
                        return keep(c, repo, dir, before, oldTag, "its remote could not be set to " + c.url() + " ("
                                + ReleaseRepo.tail(set) + ")");
                    }
                }
                ProcessRunner.Result fetch = repo.fetchTags(dir);
                if (!fetch.ok()) {
                    return keep(c, repo, dir, null, oldTag, "could not fetch its tags (" + ReleaseRepo.tail(fetch) + ")");
                }
            } else {
                if (Files.exists(dir) && !ReleaseRepo.isEmptyDir(dir)) {
                    env.say("WARN  " + label + " left out: " + dir + " exists and is not a git clone; remove it and run"
                            + " setup or update again");
                    return new Outcome(c.name(), c.url(), State.LEFT_OUT, null, null);
                }
                ProcessRunner.Result r = repo.cloneInto(c.url(), dir);
                if (!r.ok()) {
                    Dirs.deleteRecursively(dir);
                    env.say("WARN  " + label + " left out: git clone failed (" + ReleaseRepo.tail(r) + "). Check the"
                            + " address and your git sign-in.");
                    return new Outcome(c.name(), c.url(), State.LEFT_OUT, null, null);
                }
                cloned = true;
            }
            SemVer latest = repo.highestTag(dir);
            repo.checkout(dir, latest.tag());   // also when its name is the old one: a tag moved on the remote moves here
            Checked checked = lint(dir, latest.tag());
            if (checked.problem() != null) {
                // a clone made now, or one already on the failing release (no older tag to fall back to): left out whole
                return cloned || latest.tag().equals(oldTag) ? leaveOut(c, dir, checked.problem())
                        : keep(c, repo, dir, before, oldTag, checked.problem());
            }
            String commit = repo.head(dir);
            String where = latest.tag() + " (" + shortSha(commit) + ")";
            if (cloned) {
                env.say("OK    " + label + " cloned at " + where + "; lint-kit passed");
            } else if (latest.tag().equals(oldTag)) {
                env.say("OK    " + label + " stays on " + where + "; lint-kit passed");
            } else {
                env.say("OK    " + label + " moved from " + (oldTag == null ? "its old commit" : oldTag) + " to " + where
                        + "; lint-kit passed");
            }
            printWarnings(c.name(), checked.warnings());
            return new Outcome(c.name(), c.url(), State.READY, latest.tag(), commit);
        } catch (RuntimeException e) {
            String why = e instanceof AisdlcException ? e.getMessage() : e.toString();
            return cloned ? leaveOut(c, dir, why) : keep(c, repo, dir, before, oldTag, why);
        }
    }

    /** A source with no release to use: its clone is removed, and it is left out (the next setup or update clones it again). */
    private Outcome leaveOut(Configured c, Path dir, String why) {
        Dirs.deleteRecursively(dir);
        env.say("WARN  knowledge source '" + c.name() + "' left out: " + why);
        return new Outcome(c.name(), c.url(), State.LEFT_OUT, null, null);
    }

    /** A source that was here: it goes back to where it was, and stays on its tag. */
    private Outcome keep(Configured c, ReleaseRepo repo, Path dir, ReleaseRepo.Position before, String oldTag, String why) {
        if (before != null) {
            repo.restore(dir, before);
        }
        String commit = repo.head(dir);
        env.say("WARN  knowledge source '" + c.name() + "' stays on " + (oldTag != null ? oldTag : "commit " + shortSha(commit))
                + ": " + why);
        return new Outcome(c.name(), c.url(), State.KEPT, oldTag, commit);
    }

    /** A release's lint: why it may not be used (null when it may), and its knowledge warnings. */
    private record Checked(String problem, List<LintFinding> warnings) { }

    /**
     * Lints the checked-out release as a knowledge-only repo. Only the findings under {@code knowledge/} count (a source
     * with a {@code plugin/} folder is not linted as a plugin: nothing of it is registered with the CLI). A safety finding
     * fails; structure and quality findings warn.
     */
    private static Checked lint(Path dir, String tag) {
        if (!Files.isDirectory(dir.resolve(KnowledgeSources.FOLDER))) {
            return new Checked("its release " + tag + " has no knowledge folder", List.of());
        }
        LintResult lint = new KitLinter().lint(dir, LintOptions.defaults());
        List<LintFinding> knowledge = lint.knowledge();
        List<LintFinding> failures = knowledge.stream().filter(f -> f.severity() == LintFinding.Severity.FAIL).toList();
        if (failures.isEmpty()) {
            return new Checked(null, knowledge);
        }
        StringBuilder sb = new StringBuilder("its release " + tag + " breaks a safety rule of lint-kit:");
        for (LintFinding f : failures) {
            sb.append("\n  FAIL ").append(f.code()).append("  ").append(f.file()).append(": ").append(f.message());
        }
        return new Checked(sb.toString(), knowledge);
    }

    /**
     * Prints a source's knowledge warnings. A structure finding in a {@code SKILL.md} is left to the catalogue, which
     * names the skill it leaves out and why, so the same problem is not said twice.
     */
    private void printWarnings(String source, List<LintFinding> findings) {
        for (LintFinding f : findings) {
            if (f.severity() != LintFinding.Severity.WARN) {
                continue;
            }
            if (LintCodes.KNOWLEDGE_STRUCTURE.contains(f.code()) && f.file().endsWith("/SKILL.md")) {
                continue;
            }
            env.say("WARN  knowledge " + source + ": " + f.code() + "  " + f.file() + ": " + f.message());
        }
    }

    // ---- update: the open features a changed skill touches (T-12) ------------------------------------------------

    /**
     * Names each open feature on this machine ({@code repos.json}) whose {@code knowledge.applied} holds a skill whose
     * {@code SKILL.md} changed in the new catalogue, or that the catalogue no longer holds. A feature without
     * {@code knowledge} is skipped. The states are read as raw JSON, so a state of any schema reads.
     *
     * @return the lines printed, without their {@code WARN} prefix
     */
    List<String> affectedFeatures(Catalogue catalogue) {
        List<String> lines = new ArrayList<>();
        RepoRegistry registry = new RepoRegistry(env.userHome(), env.clock());
        List<String> ignored = new ArrayList<>();   // update has already named the repos that are gone
        for (Path repo : registry.repos(ignored)) {
            StateStore store = new StateStore(repo, env.clock());
            List<String> features;
            try {
                features = store.list();
            } catch (RuntimeException e) {
                env.say("WARN  cannot list the features of " + repo + ": " + e.getMessage());
                continue;
            }
            for (String feature : features) {
                JsonNode state;
                try {
                    state = Json.readTree(store.paths().stateFile(feature));
                } catch (RuntimeException e) {
                    env.say("WARN  cannot read the state of " + feature + " in " + repo + ": " + e.getMessage());
                    continue;
                }
                if (state == null || !state.isObject() || complete(state)) {
                    continue;
                }
                JsonNode applied = state.path("knowledge").path("applied");
                if (!applied.isArray()) {
                    continue;
                }
                Set<String> seen = new LinkedHashSet<>();
                for (JsonNode a : applied) {
                    String id = a.path("id").asText("");
                    if (id.isBlank() || !seen.add(id)) {
                        continue;
                    }
                    String what = change(catalogue, id, a.path("sha256").asText(""));
                    if (what != null) {
                        lines.add(repo + " " + feature + ": " + id + " " + what);
                    }
                }
            }
        }
        if (lines.isEmpty()) {
            env.say("OK    no open feature on this machine uses a skill that changed");
        } else {
            lines.forEach(l -> env.say("WARN  " + l));
        }
        return lines;
    }

    /** How the skill changed; null when it did not (or the state recorded no SHA-256 to compare with). */
    private static String change(Catalogue catalogue, String id, String recordedSha) {
        Optional<Catalogue.Entry> now = catalogue.get(id);
        if (now.isPresent()) {
            if (recordedSha.isBlank() || recordedSha.equalsIgnoreCase(String.valueOf(now.get().sha256()))) {
                return null;
            }
            return "changed (its next briefs carry the new text)";
        }
        String replacement = catalogue.replaced().get(id);
        if (replacement != null) {
            return "is replaced by " + replacement + " (knowledge.replace; its next briefs carry " + replacement + ")";
        }
        return "is no longer in the catalogue (its next briefs leave it out)";
    }

    /**
     * True when the feature is complete: {@code completedAt} is set; mode understand past stage 5; else stage 12 (13 from
     * state schema 3, where stage 12 is the retro, O-114). The engine's own rule, read from raw JSON.
     */
    static boolean complete(JsonNode state) {
        if (!state.path("completedAt").asText("").isBlank()) {
            return true;
        }
        int stage = state.path("stage").asInt(0);
        if ("understand".equals(state.path("mode").asText(""))) {
            return stage > 5;
        }
        return stage >= (state.path("schema").asInt(1) >= 3 ? 13 : 12);
    }

    static String shortSha(String sha) {
        return sha == null ? "?" : sha.substring(0, Math.min(8, sha.length()));
    }
}
