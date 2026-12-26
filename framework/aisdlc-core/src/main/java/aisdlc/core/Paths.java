package aisdlc.core;

import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Every path of the layout, relative to one repo root. The platform home and team kit are in {@link Locations}.
 * (This class is not {@code java.nio.file.Paths}.)
 */
public final class Paths {

    public static final String CONFIG_REL = ".aisdlc/config.yaml";
    public static final String LOCAL_REL = ".aisdlc/local";
    public static final String TEMPLATES_REL = ".aisdlc/templates";
    public static final String DOCS_REL = "docs/aisdlc";
    public static final String CONTRACT_REL = DOCS_REL + "/contract";
    public static final String COPILOT_LOCAL_SETTINGS_REL = ".github/copilot/settings.local.json";

    /** What {@code aisdlc start} adds to {@code .git/info/exclude}. */
    public static final List<String> EXCLUDES = List.of(LOCAL_REL + "/", COPILOT_LOCAL_SETTINGS_REL);

    private static final Pattern BRIEF_ID = Pattern.compile("^[0-9a-f]{16}$");
    /** One path segment that is safe to join: letters, digits, dot, underscore, hyphen; no leading dot. */
    private static final Pattern SEGMENT = Pattern.compile("^[A-Za-z0-9_][A-Za-z0-9._-]*$");

    private final Path root;

    public Paths(Path repoRoot) {
        this.root = repoRoot.toAbsolutePath().normalize();
    }

    public Path root() {
        return root;
    }

    // ---- .aisdlc ----

    /** Repo config (domain level): {@code .aisdlc/config.yaml}. */
    public Path repoConfig() {
        return root.resolve(CONFIG_REL);
    }

    public Path localDir() {
        return root.resolve(LOCAL_REL);
    }

    /** Machine state: {@code .aisdlc/local/<feature>.json}. */
    public Path stateFile(String feature) {
        return localDir().resolve(Feature.require(feature) + ".json");
    }

    /** SHA-256 of what the jar last wrote to the state file: {@code .aisdlc/local/<feature>.hash}. */
    public Path hashFile(String feature) {
        return localDir().resolve(Feature.require(feature) + ".hash");
    }

    public Path lockFile() {
        return localDir().resolve("state.lock");
    }

    public Path guardState() {
        return localDir().resolve("guard.json");
    }

    public Path briefsDir() {
        return localDir().resolve("briefs");
    }

    /** {@code .aisdlc/local/briefs/<id>.md}; the id is 16 hex characters (see {@link Ids#briefId()}). */
    public Path briefFile(String briefId) {
        if (briefId == null || !BRIEF_ID.matcher(briefId).matches()) {
            throw AisdlcException.internal("brief id must be 16 hex characters: " + briefId);
        }
        return briefsDir().resolve(briefId + ".md");
    }

    /** The repo level of the templates: {@code .aisdlc/templates}. */
    public Path repoTemplatesDir() {
        return root.resolve(TEMPLATES_REL);
    }

    /** The copy kept by the first write over an older state file: {@code .aisdlc/local/<feature>.json.schema1.bak}. */
    public Path stateBackup(String feature, int schema) {
        return localDir().resolve(Feature.require(feature) + ".json.schema" + schema + ".bak");
    }

    // ---- slice 1b: .aisdlc/local ----

    /** The temporary git index the tree hash uses: {@code .aisdlc/local/tree-index}. */
    public Path treeIndex() {
        return localDir().resolve("tree-index");
    }

    /** {@code .aisdlc/local/prechecks/<feature>}. */
    public Path prechecksDir(String feature) {
        return localDir().resolve("prechecks").resolve(Feature.require(feature));
    }

    /** {@code .aisdlc/local/prechecks/<feature>/PC-0001.json}. */
    public Path precheckFile(String feature, String id) {
        return prechecksDir(feature).resolve(segment(id, "precheck id") + ".json");
    }

    /** {@code .aisdlc/local/tests/<feature>}. */
    public Path testsDir(String feature) {
        return localDir().resolve("tests").resolve(Feature.require(feature));
    }

    /** {@code .aisdlc/local/tests/<feature>/T-0001.json}. */
    public Path testRunFile(String feature, String id) {
        return testsDir(feature).resolve(segment(id, "test run id") + ".json");
    }

    /** {@code .aisdlc/local/logs/<feature>}. */
    public Path logsDir(String feature) {
        return localDir().resolve("logs").resolve(Feature.require(feature));
    }

    /** The build log of a precheck or test run: {@code .aisdlc/local/logs/<feature>/<PC-or-T-id>.log}. */
    public Path buildLog(String feature, String id) {
        return logsDir(feature).resolve(segment(id, "run id") + ".log");
    }

    /** The pointer to the build that is running: {@code .aisdlc/local/logs/current.json}. */
    public Path currentBuild() {
        return localDir().resolve("logs").resolve("current.json");
    }

    public Path buildLock() {
        return localDir().resolve("build.lock");
    }

    /** {@code .aisdlc/local/pr-<feature>-<short>.md}; {@code short} is the branch's last segment ({@code plan}, {@code p1}). */
    public Path prFile(String feature, String shortName) {
        return localDir().resolve("pr-" + Feature.require(feature) + "-" + segment(shortName, "branch name") + ".md");
    }

    /** {@code .aisdlc/local/rejected/<feature>-<REV id>-plan.md}. */
    public Path rejectedPlan(String feature, String revisionId) {
        return localDir().resolve("rejected").resolve(Feature.require(feature) + "-" + segment(revisionId, "revision id") + "-plan.md");
    }

    /** {@code .aisdlc/local/docs-log.jsonl}. */
    public Path docsLog() {
        return localDir().resolve("docs-log.jsonl");
    }

    // ---- slice 1c ----

    /** {@code .aisdlc/local/usage}: usage of the UI's agent steps (1c spec section 11). */
    public Path usageDir() {
        return localDir().resolve("usage");
    }

    /** {@code .aisdlc/local/usage/<feature>.jsonl}: one line per UI agent step (1c spec section 11). */
    public Path usageFile(String feature) {
        return usageDir().resolve(Feature.require(feature) + ".jsonl");
    }

    /** {@code .aisdlc/local/approvals/<feature>.jsonl}: the permission requests of UI runs and how each was decided. */
    public Path approvalsFile(String feature) {
        return localDir().resolve("approvals").resolve(Feature.require(feature) + ".jsonl");
    }

    // ---- slice 1b: docs/aisdlc/<feature> ----

    public Path planMd(String feature) {
        return featureDir(feature).resolve("plan.md");
    }

    public Path reviewsDir(String feature) {
        return featureDir(feature).resolve("reviews");
    }

    /** The plan review's findings (D-095), owned by the jar: {@code reviews/plan-review.json}. */
    public Path planReviewJson(String feature) {
        return reviewsDir(feature).resolve("plan-review.json");
    }

    /** The rendering of the plan review's findings: {@code reviews/plan-review.md}. */
    public Path planReviewMd(String feature) {
        return reviewsDir(feature).resolve("plan-review.md");
    }

    /** Review comments on the plan before the plan PR: {@code reviews/plan.md}. */
    public Path planReviewComments(String feature) {
        return reviewsDir(feature).resolve("plan.md");
    }

    /** Review comments on the clarifications, written by the developer (slice 1c, O-78): {@code reviews/clarifications.md}. */
    public Path clarificationsReviewComments(String feature) {
        return reviewsDir(feature).resolve("clarifications.md");
    }

    /** Reviewer findings of a phase: {@code reviews/p1.json}. {@code phase} is the number, 1-based. */
    public Path reviewFindingsJson(String feature, int phase) {
        return reviewsDir(feature).resolve("p" + positive(phase) + ".json");
    }

    /** The rendering of the findings: {@code reviews/p1.md}. */
    public Path reviewFindingsMd(String feature, int phase) {
        return reviewsDir(feature).resolve("p" + positive(phase) + ".md");
    }

    /** Human PR comments for the fix path: {@code reviews/<short>-pr.md}. */
    public Path prComments(String feature, String shortName) {
        return reviewsDir(feature).resolve(segment(shortName, "branch name") + "-pr.md");
    }

    public Path reportsDir(String feature) {
        return featureDir(feature).resolve("reports");
    }

    /** The audit report: {@code reports/<short>.md}. */
    public Path auditReport(String feature, String shortName) {
        return reportsDir(feature).resolve(segment(shortName, "branch name") + ".md");
    }

    /** The quick-mode description: {@code description.md}. */
    public Path quickDescription(String feature) {
        return featureDir(feature).resolve("description.md");
    }

    /** Deviation patches written by the griller: {@code deviation-patches.yaml}. */
    public Path deviationPatches(String feature) {
        return featureDir(feature).resolve("deviation-patches.yaml");
    }

    /** The driver's choice text: {@code choice-<step id>.txt}. */
    public Path choiceFile(String feature, String stepId) {
        return featureDir(feature).resolve("choice-" + segment(stepId, "step id") + ".txt");
    }

    // ---- slice 1b: contract ----

    /** Service deviations, jar-owned: {@code docs/aisdlc/contract/deviations.yaml}. */
    public Path deviationsFile() {
        return contractDir().resolve("deviations.yaml");
    }

    /** The effective contract, jar-owned and generated: {@code docs/aisdlc/contract/<name>.effective.yaml}. */
    public Path effectiveContract(String name) {
        return contractDir().resolve(segment(name, "contract name") + ".effective.yaml");
    }

    // ---- branches, refs, names ----

    /** A phase branch: {@code <prefix>/<feature>/p<N>}. */
    public static String phaseBranch(String prefix, String feature, int phase) {
        return prefix + "/" + Feature.require(feature) + "/p" + positive(phase);
    }

    /** The last segment of a branch name: {@code plan}, {@code p1}. Used in report and PR file names. */
    public static String shortName(String branch) {
        if (branch == null || branch.isBlank()) {
            throw AisdlcException.internal("branch name is empty");
        }
        String b = branch.endsWith("/") ? branch.substring(0, branch.length() - 1) : branch;
        return b.substring(b.lastIndexOf('/') + 1);
    }

    /**
     * The git ref that saves attempt {@code n} of a work item: {@code refs/aisdlc/attempts/<feature>/<work id>/<n>}. The
     * feature is in it because every feature has a {@code P1-T1}. Local only.
     */
    public static String attemptRef(String feature, String workId, int n) {
        if (n < 1) {
            throw AisdlcException.internal("attempt number must be 1 or more: " + n);
        }
        return "refs/aisdlc/attempts/" + Feature.require(feature) + "/" + segment(workId, "work id") + "/" + n;
    }

    private static String segment(String value, String what) {
        if (value == null || !SEGMENT.matcher(value).matches() || value.contains("..")) {
            throw AisdlcException.internal(what + " is not a safe file name: " + value);
        }
        return value;
    }

    private static int positive(int n) {
        if (n < 1) {
            throw AisdlcException.internal("phase number must be 1 or more: " + n);
        }
        return n;
    }

    // ---- docs/aisdlc ----

    public Path docsRoot() {
        return root.resolve(DOCS_REL);
    }

    public Path featureDir(String feature) {
        return docsRoot().resolve(Feature.require(feature));
    }

    public Path designDir(String feature) {
        return featureDir(feature).resolve("design");
    }

    public Path designMarkdown(String feature) {
        return designDir(feature).resolve("design.md");
    }

    public Path designManifest(String feature) {
        return designDir(feature).resolve("manifest.json");
    }

    public Path chunksDir(String feature) {
        return designDir(feature).resolve("chunks");
    }

    public Path chunkFile(String feature, String chunkId) {
        return chunksDir(feature).resolve(chunkId + ".md");
    }

    public Path imagesDir(String feature) {
        return designDir(feature).resolve("images");
    }

    public Path questionsJson(String feature) {
        return featureDir(feature).resolve("questions.json");
    }

    public Path questionsMd(String feature) {
        return featureDir(feature).resolve("questions.md");
    }

    public Path findingsJson(String feature) {
        return featureDir(feature).resolve("findings.json");
    }

    public Path findingsMd(String feature) {
        return featureDir(feature).resolve("findings.md");
    }

    public Path clarificationsMd(String feature) {
        return featureDir(feature).resolve("clarifications.md");
    }

    // ---- slice 2: inputs, notes, knowledge, dependencies, retro ----

    /** {@code docs/aisdlc/<f>/inputs/}: the extra sources (DD-26), written only by the jar. */
    public Path inputsDir(String feature) {
        return featureDir(feature).resolve("inputs");
    }

    /** {@code docs/aisdlc/<f>/inputs/<name>/}; the name is checked by the caller ({@code InputNames}). */
    public Path inputDir(String feature, String name) {
        Path dir = inputsDir(feature).resolve(name).normalize();
        if (!dir.getParent().equals(inputsDir(feature).normalize())) {
            throw AisdlcException.usage("not a source name: " + name);
        }
        return dir;
    }

    public Path inputManifest(String feature, String name) {
        return inputDir(feature, name).resolve("manifest.json");
    }

    /** {@code docs/aisdlc/<f>/notes.md}: the developer's notes (DD-26), written only by the jar. */
    public Path notesMd(String feature) {
        return featureDir(feature).resolve("notes.md");
    }

    /** {@code docs/aisdlc/<f>/knowledge-flags.json}: the griller's flags (DD-32). */
    public Path knowledgeFlags(String feature) {
        return featureDir(feature).resolve("knowledge-flags.json");
    }

    /** {@code docs/aisdlc/<f>/retro-suggestions.json}: the retro agent's file, read and deleted by {@code retro suggest}. */
    public Path retroSuggestions(String feature) {
        return featureDir(feature).resolve("retro-suggestions.json");
    }

    /** {@code .aisdlc/local/deps.md}: the dependency map agents read (DD-29). */
    public Path depsMap() {
        return localDir().resolve("deps.md");
    }

    /** {@code .aisdlc/local/deps.json}: the dependency map for the jar. */
    public Path depsJson() {
        return localDir().resolve("deps.json");
    }

    /** {@code .aisdlc/local/knowledge/reads.jsonl}: every {@code knowledge find} and {@code show} (DD-28). */
    public Path knowledgeReads() {
        return localDir().resolve("knowledge").resolve("reads.jsonl");
    }

    /** {@code .aisdlc/local/retro/}. */
    public Path retroDir() {
        return localDir().resolve("retro");
    }

    public Path retroReport(String feature) {
        return retroDir().resolve(Feature.require(feature) + ".md");
    }

    public Path retroJson(String feature) {
        return retroDir().resolve(Feature.require(feature) + ".json");
    }

    // ---- contract ----

    public Path contractDir() {
        return root.resolve(CONTRACT_REL);
    }

    public Path pinFile() {
        return contractDir().resolve("pin.json");
    }

    /** {@code docs/aisdlc/contract/<name>.yaml}. */
    public Path contractFile(String name) {
        return contractDir().resolve(name + ".yaml");
    }

    // ---- other ----

    public Path copilotLocalSettings() {
        return root.resolve(COPILOT_LOCAL_SETTINGS_REL);
    }

    /** The plan branch: {@code <prefix>/<feature>/plan}. */
    public static String planBranch(String prefix, String feature) {
        return prefix + "/" + Feature.require(feature) + "/plan";
    }

    /** The path relative to the repo root, with forward slashes (for display, git and guards). */
    public String rel(Path path) {
        Path abs = path.isAbsolute() ? path.normalize() : root.resolve(path).normalize();
        return root.relativize(abs).toString().replace('\\', '/');
    }
}
