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
