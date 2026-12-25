package aisdlc.engine;

import aisdlc.core.AisdlcException;
import aisdlc.core.Feature;
import aisdlc.core.FeatureState;
import aisdlc.core.Ids;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import aisdlc.core.StateStore;
import aisdlc.core.TextFiles;
import aisdlc.core.UserHome;
import aisdlc.plan.PlanDoc;
import aisdlc.questions.ClarificationsDoc;
import aisdlc.questions.Notes;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Linked features (slice 2, DD-30; spec section 11): work that belongs in another repo is a feature of its own in that
 * repo, linked to the home feature. Each repo keeps its own rules (branches, guards, tree hash, precheck).
 *
 * <ul>
 *   <li><b>The linked side</b> ({@code start --linked-to <home repo path>#<home feature>}): the state records
 *       {@code link} (the home clone's path, its repo ID, the home feature), and the jar builds one technical input source,
 *       {@code linked-<home feature>}, from the home feature: its TRs whose {@code Repo} names this repo (by folder name
 *       or by the remote's repo name), all its active notes, and its {@code ## Knowledge applied}. It is an ordinary
 *       document source (DD-26), so nothing new is needed to ingest or grill it.</li>
 *   <li><b>The home side</b> (T-14, O-117): the home finds its linked features by reading {@code repos.json} in the user
 *       home and each listed repo's states, for a {@code link} that names this repo and feature.</li>
 * </ul>
 *
 * <p>The other repo is only ever read: this class writes nothing anywhere. The one exception to "a step of one repo
 * never writes in another" is {@link LibraryWork} (DD-34), where the jar clones an application's library and starts its
 * linked feature. An engine without a user home (tests and tools) finds no linked feature, and never reads the
 * developer's real {@code repos.json}.
 */
public final class Links {

    /** The prefix of the input source a linked feature gets from its home feature. */
    public static final String SOURCE_PREFIX = "linked-";
    /** The kind of that source: the home feature's TRs and notes are technical (DD-27). */
    public static final String SOURCE_KIND = "technical";
    /** The placeholder of the planner's brief that carries the linked features (empty for a feature with none). */
    public static final String PLANNER_KEY = "linked";

    private static final Pattern TR_HEADING = Pattern.compile("^###\\s+(TR-\\d+)\\s*:.*$");

    private final Engine engine;

    public Links(Engine engine) {
        this.engine = engine;
    }

    /** The home of a linked feature, as {@code --linked-to} names it: the home clone's folder and the home feature. */
    public record Home(Path root, String feature) {
    }

    /** One linked feature the home found: its repo's folder and ID, its name and its state (read only). */
    public record Linked(Path root, String repoId, String feature, FeatureState state) {

        /** {@code util-x in D:/repos/util-x (stage 8, build, phase P1)}, with the path as this OS writes it. */
        public String describe() {
            return feature + " in " + root + " (" + where(state) + ")";
        }
    }

    // ---- the linked side: start --linked-to ----

    /**
     * {@code <home repo path>#<home feature>}: the path may be quoted; the feature follows the last {@code #}. Exit 2
     * when the form is wrong, the home repo or feature does not exist, or the home is this repo.
     */
    public Home requireHome(String linkedTo) {
        String value = linkedTo == null ? "" : linkedTo.strip();
        int hash = value.lastIndexOf('#');
        if (hash <= 0 || hash == value.length() - 1) {
            throw AisdlcException.usage("--linked-to takes <home repo path>#<home feature>, for example "
                    + "D:\\repos\\order-service#order-status; not '" + linkedTo + "'");
        }
        String feature = value.substring(hash + 1).strip();
        String path = unquote(value.substring(0, hash));
        if (!Feature.isValid(feature)) {
            throw AisdlcException.usage("--linked-to: '" + feature + "' is not a feature name");
        }
        Path root;
        try {
            root = Path.of(path).toAbsolutePath().normalize();
        } catch (InvalidPathException e) {
            throw AisdlcException.usage("--linked-to: '" + path + "' is not a path on this machine");
        }
        if (!Files.isDirectory(root)) {
            throw AisdlcException.usage("--linked-to: there is no home repo at " + root + " (give the path of its clone on "
                    + "this machine)");
        }
        if (same(root.toString(), engine.root().toString())) {
            throw AisdlcException.usage("--linked-to names this repo; a linked feature lives in another repo than its "
                    + "home feature");
        }
        if (!new StateStore(root).exists(feature)) {
            throw AisdlcException.usage("--linked-to: the repo at " + root + " has no feature " + feature + " (its state "
                    + ".aisdlc/local/" + feature + ".json is missing)");
        }
        return new Home(root, feature);
    }

    /** The {@code link} a linked feature's state records. */
    public FeatureState.Link link(Home home) {
        FeatureState.Link l = new FeatureState.Link();
        l.homeRepo = home.root().toString();
        l.homeRepoId = repoId(home.root());
        l.homeFeature = home.feature();
        l.at = engine.clock().iso();
        return l;
    }

    /** {@code linked-<home feature>}, cut to the 40 characters a source name may have. */
    public static String sourceName(String homeFeature) {
        String name = SOURCE_PREFIX + homeFeature;
        if (name.length() > 40) {
            name = name.substring(0, 40);
        }
        while (name.endsWith("-")) {
            name = name.substring(0, name.length() - 1);
        }
        return name;
    }

    /** The home feature's {@code clarifications.md}: the file the source mostly comes from ("changed since it was added"). */
    public static Path originFile(Home home) {
        return new Paths(home.root()).clarificationsMd(home.feature());
    }

    /**
     * The text of the linked feature's input source, as Markdown: the home feature's TRs whose {@code Repo} names this
     * repo (each as the record has it), its active notes, and its {@code ## Knowledge applied}. Reads only.
     */
    public String sourceText(Home home) {
        Paths homePaths = new Paths(home.root());
        Path clar = homePaths.clarificationsMd(home.feature());
        String clarText = Files.isRegularFile(clar) ? TextFiles.normalizeNewlines(TextFiles.read(clar)) : "";
        ClarificationsDoc doc = clarText.isEmpty() ? null : ClarificationsDoc.parse(clarText);
        StringBuilder sb = new StringBuilder();
        sb.append("# Linked from ").append(home.feature()).append("\n\n");
        sb.append("This feature is linked to feature ").append(home.feature()).append(" in the repo at ")
                .append(home.root()).append(". This source holds the technical requirements of that feature for this ")
                .append("repo, its active notes and its knowledge applied, as they were when this feature started. The ")
                .append("home feature is only read.\n\n");
        sb.append("## Technical requirements for this repo\n\n");
        List<String> blocks = new ArrayList<>();
        if (doc != null) {
            for (ClarificationsDoc.Item tr : doc.technical()) {
                if (namesThisRepo(tr.key("repo"))) {
                    blocks.add(rawBlock(clarText, tr.id()));
                }
            }
        }
        sb.append(blocks.isEmpty() ? "None. No technical requirement of the home feature names this repo.\n\n"
                : String.join("\n\n", blocks) + "\n\n");
        sb.append("## Notes of the home feature\n\n");
        List<Notes.Note> notes = Notes.load(home.root(), home.feature()).active();
        if (notes.isEmpty()) {
            sb.append("None.\n\n");
        }
        for (Notes.Note n : notes) {
            sb.append("### ").append(n.id()).append("\n\n").append(plain(n.text())).append("\n\n");
        }
        sb.append("## Knowledge applied in the home feature\n\n");
        List<String> applied = knowledgeLines(clarText);
        sb.append(applied.isEmpty() ? "None.\n" : String.join("\n", applied) + "\n");
        if (!clarText.isEmpty() && isLibraryOf(home)) {
            // DD-34: the home application keeps its API code here, so this repo builds the whole API: the whole record
            sb.append("\n## The home feature's whole record\n\n").append("The home application keeps the code and the tests ")
                    .append("of its APIs in this repo, so this feature builds the whole API. This is the home feature's ")
                    .append("clarifications record, with its headings moved down two levels. Build to it.\n\n")
                    .append(demoted(clarText)).append("\n");
        }
        return sb.toString();
    }

    /**
     * True when {@code feature} here is linked to a home that names this repo among its libraries (DD-34): the repo is
     * then an API library, also while it is still empty. False when the feature is not linked or its home is gone.
     */
    public boolean linkedAsLibrary(String feature) {
        if (feature == null || !engine.store().exists(feature)) {
            return false;
        }
        FeatureState s = engine.store().read(feature);
        if (s.link == null || s.link.homeRepo == null || s.link.homeFeature == null) {
            return false;
        }
        try {
            Path root = Path.of(s.link.homeRepo);
            return Files.isDirectory(root) && isLibraryOf(new Home(root, s.link.homeFeature));
        } catch (InvalidPathException | AisdlcException e) {
            return false;
        }
    }

    /** True when the home names this repo among its libraries ({@link ProjectLibraries}): set or inferred. */
    private boolean isLibraryOf(Home home) {
        Engine homeEngine = new Engine(home.root(), engine.locations(), engine.clock(), engine.jar());
        Set<String> names = repoNames();
        for (String lib : ProjectLibraries.of(homeEngine, home.feature())) {
            if (names.contains(lib.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Every Markdown heading two levels down, so a record nests under this source's own headings. Lines inside a fenced
     * code block are left as they are (review W19): a {@code # comment} in a YAML sample is no heading.
     */
    static String demoted(String text) {
        List<String> out = new ArrayList<>();
        String fence = null;
        for (String line : text.split("\n", -1)) {
            String t = line.stripLeading();
            if (fence == null && (t.startsWith("```") || t.startsWith("~~~"))) {
                fence = t.substring(0, 3);
                out.add(line);
                continue;
            }
            if (fence != null) {
                if (t.startsWith(fence)) {
                    fence = null;
                }
                out.add(line);
                continue;
            }
            out.add(line.startsWith("#") ? "##" + line : line);
        }
        return String.join("\n", out).strip();
    }

    /** The lines of a {@code ### TR-nn:} item, from its heading to the next heading. */
    static String rawBlock(String text, String id) {
        List<String> out = new ArrayList<>();
        boolean in = false;
        for (String line : text.split("\n", -1)) {
            var m = TR_HEADING.matcher(line.stripTrailing());
            if (m.matches()) {
                if (in) {
                    break;
                }
                in = m.group(1).equals(id);
            } else if (in && (line.startsWith("## ") || line.startsWith("# ") || line.startsWith("### "))) {
                break;
            }
            if (in) {
                out.add(line.stripTrailing());
            }
        }
        while (!out.isEmpty() && out.get(out.size() - 1).isBlank()) {
            out.remove(out.size() - 1);
        }
        return String.join("\n", out);
    }

    /** The list lines of {@code ## Knowledge applied}, as written. */
    static List<String> knowledgeLines(String clarText) {
        List<String> out = new ArrayList<>();
        boolean in = false;
        for (String line : clarText.split("\n", -1)) {
            if (line.startsWith("## ")) {
                in = line.substring(3).strip().equals(ClarificationsDoc.KNOWLEDGE);
                continue;
            }
            if (in && line.startsWith("- ")) {
                out.add(line.stripTrailing());
            }
        }
        return out;
    }

    /** A note's text, with a line that starts with {@code #} escaped, so a note cannot make a heading of the source. */
    private static String plain(String text) {
        List<String> out = new ArrayList<>();
        for (String line : TextFiles.normalizeNewlines(text).strip().split("\n", -1)) {
            out.add(line.stripLeading().startsWith("#") ? "\\" + line.stripLeading() : line);
        }
        return String.join("\n", out);
    }

    // ---- which repo this is ----

    /** The repo's ID as the UI makes it: the first 12 hex characters of the SHA-256 of its normalised path. */
    public static String repoId(Path root) {
        String s = root.toAbsolutePath().normalize().toString().replace('\\', '/');
        return Ids.sha256(File.separatorChar == '\\' ? s.toLowerCase(Locale.ROOT) : s).substring(0, 12);
    }

    /** This repo's names, lower case: its folder's name, and the repo name in its remote's URL when it has one. */
    public Set<String> repoNames() {
        Set<String> out = new LinkedHashSet<>();
        Path name = engine.root().getFileName();
        if (name != null) {
            out.add(name.toString().toLowerCase(Locale.ROOT));
        }
        try {
            String remote = engine.config().getString("branches.remote", "origin");
            aisdlc.core.Git.Result r = engine.git().exec("remote", "get-url", remote);
            if (r.exitCode() == 0 && !r.out().isBlank()) {
                String last = lastSegment(r.out().strip());
                if (!last.isEmpty()) {
                    out.add(last);
                }
            }
        } catch (RuntimeException e) {
            // no git or no remote: the folder name alone
        }
        return out;
    }

    /**
     * True when a TR's {@code Repo} value names this repo: the value, its first word, or the last part of a path or URL
     * in it equals this repo's folder name or its remote's repo name (case ignored, a {@code .git} end dropped).
     */
    public boolean namesThisRepo(String value) {
        if (value == null || value.isBlank() || value.strip().equalsIgnoreCase("none")) {
            return false;
        }
        String v = value.replace("`", "").replace("\"", "").replace("'", "").strip().toLowerCase(Locale.ROOT);
        Set<String> names = repoNames();
        Set<String> candidates = new LinkedHashSet<>();
        candidates.add(v);
        candidates.add(v.split("\\s+")[0]);
        candidates.add(lastSegment(v.split("\\s+")[0]));
        candidates.add(lastSegment(v));
        for (String c : candidates) {
            String x = c.endsWith(".git") ? c.substring(0, c.length() - 4) : c;
            if (names.contains(x)) {
                return true;
            }
        }
        return false;
    }

    /** The last part of a path or URL, lower case, without {@code .git}. */
    static String lastSegment(String s) {
        String t = s.strip();
        while (t.endsWith("/") || t.endsWith("\\")) {
            t = t.substring(0, t.length() - 1);
        }
        int cut = Math.max(Math.max(t.lastIndexOf('/'), t.lastIndexOf('\\')), t.lastIndexOf(':'));
        String last = (cut >= 0 ? t.substring(cut + 1) : t).toLowerCase(Locale.ROOT);
        return last.endsWith(".git") ? last.substring(0, last.length() - 4) : last;
    }

    // ---- the home side (T-14, O-117) ----

    /**
     * The features in the repos of {@code repos.json} whose {@code link} names this repo (by path or by repo ID) and this
     * feature, sorted by repo and name. Reads only; a repo or state that cannot be read is passed over.
     */
    public List<Linked> linkedFeatures(String feature) {
        List<Linked> out = new ArrayList<>();
        String here = engine.root().toString();
        String hereId = repoId(engine.root());
        for (Path repo : listedRepos()) {
            if (same(repo.toString(), here)) {
                continue;
            }
            StateStore store = new StateStore(repo);
            List<String> names;
            try {
                names = store.list();
            } catch (RuntimeException e) {
                continue;
            }
            for (String f : names) {
                try {
                    FeatureState s = store.read(f);
                    FeatureState.Link l = s.link;
                    if (l != null && feature.equals(l.homeFeature) && f.equals(s.feature)
                            && ((l.homeRepo != null && same(l.homeRepo, here)) || hereId.equals(l.homeRepoId))) {
                        out.add(new Linked(repo, repoId(repo), f, s));
                    }
                } catch (RuntimeException e) {
                    // a state this jar cannot read: passed over
                }
            }
        }
        return out;
    }

    /** The linked feature of that name, if the home finds one. */
    public Optional<Linked> find(String feature, String linkedName) {
        return linkedFeatures(feature).stream().filter(l -> l.feature().equals(linkedName)).findFirst();
    }

    /** The names of the feature's linked features. */
    public Set<String> linkedNames(String feature) {
        Set<String> out = new LinkedHashSet<>();
        for (Linked l : linkedFeatures(feature)) {
            out.add(l.feature());
        }
        return out;
    }

    /**
     * What {@code check plan} needs to warn about a {@code Needs} entry that names no linked feature: the names of the
     * linked features when {@code plan.md} has a {@code Needs} entry, else null (nothing is read then).
     */
    public Set<String> namesForPlan(String feature) {
        Path file = engine.paths().planMd(feature);
        if (!Files.isRegularFile(file)) {
            return null;
        }
        boolean any = PlanDoc.read(file).tasks().stream().anyMatch(t -> !t.needs().isEmpty());
        return any ? linkedNames(feature) : null;
    }

    /** The repos of {@code repos.json} that hold an {@code .aisdlc} folder, each once; empty without a user home. */
    List<Path> listedRepos() {
        UserHome home = engine.userHome();
        List<Path> out = new ArrayList<>();
        if (home == null || !Files.isRegularFile(home.reposJson())) {
            return out;
        }
        JsonNode root;
        try {
            root = Json.readTree(home.reposJson());
        } catch (RuntimeException e) {
            return out;
        }
        Set<String> seen = new LinkedHashSet<>();
        for (JsonNode r : root.path("repos")) {
            String p = r.path("path").asText("");
            if (p.isBlank()) {
                continue;
            }
            try {
                Path repo = Path.of(p).toAbsolutePath().normalize();
                String key = File.separatorChar == '\\' ? repo.toString().toLowerCase(Locale.ROOT) : repo.toString();
                if (Files.isDirectory(repo.resolve(".aisdlc")) && seen.add(key)) {
                    out.add(repo);
                }
            } catch (RuntimeException e) {
                // a path this OS cannot read: passed over
            }
        }
        return out;
    }

    /**
     * True when the linked feature's state shows phase {@code n}'s stage 8 left (its tasks done): it is at a later phase,
     * at stage 9 or 10 of that phase, or past the phases.
     */
    public static boolean phaseBuilt(FeatureState linked, int n) {
        if (linked == null || n < 1) {
            return false;
        }
        if (linked.stage > Stages.PHASE_LAST) {
            return !FeatureState.MODE_UNDERSTAND.equals(linked.mode);
        }
        if (!Stages.isPhaseStage(linked.stage)) {
            return false;
        }
        return linked.phase > n || (linked.phase == n && linked.stage > Stages.PHASE_FIRST);
    }

    /** {@code stage 8, build, phase P1}, {@code stage 4, grill} or {@code complete}. */
    static String where(FeatureState s) {
        if (Engine.isComplete(s)) {
            return "complete";
        }
        return "stage " + s.stage + ", " + Stages.name(s.stage) + (Stages.isPhaseStage(s.stage) && s.phase > 0
                ? ", phase P" + s.phase : "");
    }

    // ---- the planner's brief and the PR text ----

    /**
     * The planner brief's {@value #PLANNER_KEY} value: empty for a feature with no linked feature, so its brief renders
     * as before; else the linked features, and the {@code Needs} rules, with the last-phase task that moves to the
     * released version of each.
     */
    public Map<String, String> planner(String feature) {
        Map<String, String> v = new LinkedHashMap<>();
        List<Linked> linked = linkedFeatures(feature);
        if (linked.isEmpty()) {
            v.put(PLANNER_KEY, "");
            return v;
        }
        List<String> lines = new ArrayList<>();
        for (Linked l : linked) {
            lines.add("- " + l.describe());
        }
        String first = linked.get(0).feature();
        v.put(PLANNER_KEY, "\n\nThe linked features. Part of this work is built in other repos, as linked features of this "
                + "feature:\n\n" + String.join("\n", lines) + "\n\n"
                + "A task that needs a phase of a linked feature carries the key `Needs: <linked feature>#P<n>`, for "
                + "example `Needs: " + first + "#P1`. The jar starts that task only when that phase is built. Until a "
                + "library is released, this service builds against its snapshot in the local Maven repository, and the "
                + "pipeline cannot resolve a snapshot. So the last phase has one more task for each linked feature that a "
                + "task needs: \"Move to the released version of <linked feature>\", with `Needs: <linked feature>#released`. "
                + "That task changes the library's version line in the POM to the released version.");
        return v;
    }

    /**
     * The PR description's section for a home feature's phase PR: the linked features' PRs to merge and release first.
     * Empty for a feature with no linked feature, and for the plan PR, so their descriptions are as before.
     */
    public String prSection(String feature, boolean planPr) {
        if (planPr) {
            return "";
        }
        List<Linked> linked = linkedFeatures(feature);
        if (linked.isEmpty()) {
            return "";
        }
        List<String> lines = new ArrayList<>();
        for (Linked l : linked) {
            List<String> prs = new ArrayList<>();
            for (FeatureState.Pr p : l.state().prs) {
                if (!"phase".equals(p.kind)) {
                    continue;
                }
                String what = (p.number == null ? "the PR of " + p.phase + " (not opened yet)" : "PR " + p.number + " ("
                        + p.phase + ")") + (p.merged != null ? ", merged" : ", not merged yet")
                        + (p.link == null ? "" : ": " + p.link);
                prs.add(what);
            }
            lines.add("- " + l.feature() + " in " + l.root() + ": " + (prs.isEmpty() ? "no PR is prepared yet ("
                    + where(l.state()) + ")" : String.join("; ", prs)) + ".");
        }
        return "## Merge and release first\n\nThis feature builds on linked features in other repos. Merge their PRs and "
                + "release their libraries before this PR: its pipeline resolves only released versions.\n\n"
                + String.join("\n", lines);
    }

    /** The features list's line for a linked feature: {@code linked to <home feature> in <home repo>}; else null. */
    public static String linkLine(FeatureState s) {
        if (s == null || s.link == null || s.link.homeFeature == null) {
            return null;
        }
        return "linked to " + s.link.homeFeature + " in " + (s.link.homeRepo == null ? "another repo" : s.link.homeRepo);
    }

    // ---- helpers ----

    private static String unquote(String raw) {
        String s = raw == null ? "" : raw.strip();
        if (s.length() >= 2 && (s.charAt(0) == '"' || s.charAt(0) == '\'') && s.charAt(s.length() - 1) == s.charAt(0)) {
            return s.substring(1, s.length() - 1).strip();
        }
        return s.replace("\"", "").strip();
    }

    /** Two paths name the same folder (case ignored on Windows, separators either way). */
    static boolean same(String a, String b) {
        try {
            String x = Path.of(a).toAbsolutePath().normalize().toString().replace('\\', '/');
            String y = Path.of(b).toAbsolutePath().normalize().toString().replace('\\', '/');
            return File.separatorChar == '\\' ? x.equalsIgnoreCase(y) : x.equals(y);
        } catch (InvalidPathException e) {
            return false;
        }
    }
}
