package aisdlc.engine;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import aisdlc.questions.ClarificationsDoc;
import aisdlc.vcs.GitCli;
import aisdlc.vcs.SiblingClone;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The application drives its API library (DD-34, design section 17; the user, 2026-12-24): the developer works in the
 * application only, and the workflow decides whether the library must change, clones it, starts a linked feature in it
 * (its own branches), and the library's green phases install a snapshot the application builds against (DD-30's
 * {@code install} step). Agents still never clone: the jar does.
 *
 * <ol>
 *   <li><b>The question</b> ({@link #structure}, D-089), before the first questioning run (stage 4, or quick mode's
 *       technical run): one tier (the APIs in this repo) or two tier (in an API library repo, and which). It is the
 *       grilling's first question, asked by the jar with what it found in the code; the configuration
 *       ({@code project.libraries}) settles it without a question. In batch mode the jar's guess is recorded as an
 *       assumption.</li>
 *   <li><b>The note</b> ({@link #noteIfDue}), right after the answer: when the application has libraries
 *       ({@link ProjectLibraries}), the jar adds one note saying that the API's code and tests belong in them, and which
 *       dependency facts the requirements must hold. The griller traces it to technical requirements with
 *       {@code Repo: <library>}, as for any note.</li>
 *   <li><b>The start</b> ({@link #startLinked}), before the planner's first run: for each library a requirement names
 *       with no linked feature yet, the jar finds its clone next to this repo or clones it (same Azure DevOps project,
 *       {@link SiblingClone}). An existing clone must be clean; it is fetched, switched to its base branch and brought
 *       up to date with a fast-forward, and the developer is told (review W8). The jar starts the feature of the same
 *       name and mode there, linked to this one (a quick change starts a quick one, review W13), pins the contract this
 *       feature left (the effective one when there is one), and says the inputs are complete. A feature in the library
 *       that is linked to this one under another name is found and used (review W7). One grilling serves both (D-089; the
 *       user, 2026-12-26: "one round of grilling session for everything"): the library's feature skips stages 1 to 5
 *       and starts at its plan, from this feature's record ({@link #libraryRecord}). Its plan and its PRs are still
 *       approved there. The planner here then sees the linked feature, and this feature's tasks wait for its phases with
 *       {@code Needs}.</li>
 * </ol>
 *
 * <p>This is the one place where a step of this repo writes in another repo (DD-30 keeps one session in one repo, and
 * {@link Links} only reads): the clone, its base branch, and the linked feature's start, all made by the jar, before any
 * agent of the library runs. The library's own stages then run in its own folder.
 */
final class LibraryWork {

    static final String NOTED = "library.noted";
    static final String STARTED = "library.started";
    /** The developer's answer to the grilling's first question, one tier or two (D-089). */
    static final String STRUCTURE = "library.structure";
    /** In the library: its feature starts at its plan, from the application's record (D-089). */
    static final String FROM_HOME = "library.from-home";
    /** The open step's data key of the structure question. */
    static final String D_STRUCTURE = "structure";
    static final String HERE = "here";
    static final String OTHER = "other";
    static final String LIB_PREFIX = "lib:";
    /** The source of the note the jar writes. */
    static final String NOTE_SOURCE = "aisdlc, from the project's libraries";
    /** How the developer goes on after doing what an answer of this class asks. */
    private static final String GO_ON = "type /aisdlc:plan again (in the web UI: Run on the stage page)";

    private final Engine engine;

    LibraryWork(Engine engine) {
        this.engine = engine;
    }

    // ---- 1. the note ----

    /** Adds the libraries note once, when the application has libraries; returns one line for the answer, or null. */
    String noteIfDue(StepContext ctx) {
        FeatureState s = ctx.state();
        if (noted(s) || s.link != null) {
            return null;
        }
        List<String> libs = ProjectLibraries.of(engine, ctx.feature());
        if (libs.isEmpty()) {
            return null;
        }
        String names = String.join(", ", libs);
        String one = libs.size() == 1 ? "it" : "them";
        String repo = libs.size() == 1 ? "the library repo " + libs.get(0) : "the library repos " + names;
        String text = "This application keeps the code and all the tests of its APIs in " + repo + ", not in this repo. "
                + "Each requirement that changes an API's code or its tests is a technical requirement with Repo: "
                + (libs.size() == 1 ? libs.get(0) : "the library it belongs in") + ". This repo keeps only the dependency on "
                + one + ", its wiring, and a smoke test that the application starts with " + one + ". The requirements "
                + "also say the dependency: the library's groupId and artifactId (the artifactId is the repo name), the "
                + "version this application uses while both change (a SNAPSHOT, which aisdlc installs locally), and the "
                + "entry in this repo's pom.xml; ask the developer what the inputs do not say. (" + from(s) + ")";
        aisdlc.questions.Notes.Note n = new GatherInputs(engine).noteAdd(ctx.feature(), text, NOTE_SOURCE);
        ctx.record(NOTED, AttemptLoop.detail("note", n.id(), "libraries", new ArrayList<>(libs), "configured",
                ProjectLibraries.configured(engine), "from", fromKey(s)));
        return "aisdlc added note " + n.id() + ": the API's code and tests belong in " + names + ".";
    }

    private static boolean noted(FeatureState s) {
        return s.history.stream().anyMatch(h -> NOTED.equals(h.event));
    }

    /** Where the list of libraries came from: setting, answer, guess or inferred. */
    private String fromKey(FeatureState s) {
        if (ProjectLibraries.configured(engine)) {
            return "setting";
        }
        String how = null;
        for (FeatureState.HistoryEntry h : s.history) {
            if (STRUCTURE.equals(h.event) && h.detail != null) {
                how = String.valueOf(h.detail.get("how"));
            }
        }
        return "asked".equals(how) ? "answer" : "assumed".equals(how) ? "guess" : "inferred";
    }

    /** Where the list of libraries came from, for the note. */
    private String from(FeatureState s) {
        String key = fromKey(s);
        if (key.equals("setting")) {
            return "From the setting project.libraries.";
        }
        if (key.equals("answer")) {
            return "The developer's answer in the grilling.";
        }
        if (key.equals("guess")) {
            return "aisdlc's guess in batch mode, from the code. If it is wrong, withdraw this note and set project.libraries "
                    + "in .aisdlc/config.yaml (none for one tier).";
        }
        return "Inferred: this application has no controller of its own, and its internal dependencies hold controllers. If "
                + "that is wrong, withdraw this note and set project.libraries: none in .aisdlc/config.yaml.";
    }

    // ---- 0. the question: one tier or two (D-089) ----

    /**
     * Before the first questioning run: where this feature's API work goes. Asked once, as a choice, in an application
     * (a class starts Spring Boot, {@link aisdlc.core.ProjectLayout#APPLICATION}) that is not clearly one tier, unless the
     * configuration settles it ({@link ProjectLibraries#settled}), the feature was noted before D-089, or it is linked, in
     * mode understand, or a quick change with no API change. Clearly one tier: the application has controllers of its own,
     * and no internal dependency or earlier feature points to a library. In batch mode the jar's guess is recorded as an
     * assumption and said. Then the note, when the answer names libraries. Empty when the stage goes on.
     */
    Optional<Answer> structure(StepContext ctx) {
        FeatureState s = ctx.state();
        if (s.link != null || FeatureState.MODE_UNDERSTAND.equals(s.mode)
                || (s.quick != null && Boolean.FALSE.equals(s.quick.apiChange))) {
            return Optional.empty();
        }
        if (!noted(s) && !ProjectLibraries.settled(engine) && ProjectLibraries.answered(s).isEmpty() && open(ctx)) {
            if (!ctx.batch() && !s.grill.batch) {
                return Optional.of(askStructure(ctx));
            }
            List<String> guess = ProjectLibraries.of(engine, ctx.feature());
            ctx.record(STRUCTURE, AttemptLoop.detail("tier", guess.isEmpty() ? "one" : "two", "libraries",
                    new ArrayList<>(guess), "how", "assumed"));
            ctx.warn("Batch mode, so nobody was asked where the APIs go: aisdlc took " + (guess.isEmpty()
                    ? "one tier (the APIs in this repo)" : "two tier (the APIs in " + String.join(", ", guess) + ")")
                    + " from the code. If that is wrong, set project.libraries in .aisdlc/config.yaml (none for one tier).");
        }
        String line = noteIfDue(ctx);
        if (line != null) {
            ctx.warn(line);
        }
        return Optional.empty();
    }

    /** True when the question is worth asking: an application that is not clearly one tier. */
    private boolean open(StepContext ctx) {
        if (aisdlc.core.ProjectLayout.of(engine.root(), engine.config()) != aisdlc.core.ProjectLayout.APPLICATION) {
            return false; // a repo with no application class yet: the start's note says how to set the layout (X8)
        }
        return !ProjectLibraries.hasOwnControllers(engine.root())
                || !ProjectLibraries.candidates(engine, ctx.feature()).isEmpty();
    }

    private Answer askStructure(StepContext ctx) {
        String feature = ctx.feature();
        String repo = String.valueOf(engine.root().getFileName());
        List<String> deps = ProjectLibraries.inferred(engine);
        List<String> offered = ProjectLibraries.candidates(engine, feature);
        boolean own = ProjectLibraries.hasOwnControllers(engine.root());
        List<String> found = new ArrayList<>();
        found.add("- " + repo + (own ? " has controllers of its own in src/main." : " has no controller of its own in src/main."));
        for (String lib : offered) {
            found.add("- " + lib + (deps.contains(lib) ? " is an internal dependency whose sources hold controllers."
                    : " is the library an earlier feature of this repo used."));
        }
        if (deps.isEmpty()) {
            found.add("- No internal dependency with controllers. A library this repo does not depend on yet, such as a "
                    + "new repo, cannot be seen: type its name.");
        }
        String detail = "What aisdlc found:\n" + String.join("\n", found) + "\n\nOne tier: the code and the tests of the "
                + "APIs are in this repo. Two tier: they are in an API library repo, named as its artifactId; this repo keeps "
                + "only the dependency, the wiring and a smoke test that the application starts with it. For two tier, "
                + "aisdlc clones the library into " + cloneFolder("library").getParent() + " and works "
                + "there as a linked feature, from this feature's "
                + "record: there is no second grilling.";
        List<Answer.Choice> choices = new ArrayList<>();
        choices.add(choice(HERE, "One tier: in this repo, " + repo, false));
        for (String lib : offered) {
            choices.add(choice(LIB_PREFIX + lib, "Two tier: in the API library " + lib, false));
        }
        choices.add(choice(OTHER, "Two tier: in " + (offered.isEmpty() ? "an" : "another") + " API library repo (type its "
                + "name; several with commas)", true));
        StepContext.ChoiceCall call = new StepContext.ChoiceCall(Answer.ASK_STRUCTURE, "Where do the code and the tests of "
                + "this feature's APIs go?", detail, choices, "The grilling's first question: one tier (the APIs in this "
                + "repo) or two tier (the APIs in a library repo).");
        call.data(D_STRUCTURE, true);
        return ctx.askChoice(call);
    }

    private static Answer.Choice choice(String value, String label, boolean needsText) {
        return new Answer.Choice(value, label, needsText);
    }

    /** True for the structure question's step. */
    static boolean isStructureAsk(OpenStepView step) {
        return step.isAsk() && step.data().containsKey(D_STRUCTURE);
    }

    /** The developer's answer to the structure question: recorded, so {@link ProjectLibraries} uses it. */
    void afterStructure(StepContext ctx, OpenStepView step, AfterReport report) {
        String c = report.choice();
        List<String> libs;
        if (HERE.equals(c)) {
            libs = List.of();
        } else if (c != null && c.startsWith(LIB_PREFIX)) {
            libs = List.of(c.substring(LIB_PREFIX.length()));
        } else if (OTHER.equals(c)) {
            List<String> typed = new ArrayList<>();
            List<String> bad = new ArrayList<>();
            for (String part : (report.text() == null ? "" : report.text()).split("[,;\\r\\n]+")) {
                String w = part.replace("`", "").replace("\"", "").replace("'", "").strip();
                if (w.isEmpty()) {
                    continue;
                }
                String name = w.contains("/") || w.contains("\\") ? Links.lastSegment(w) : (w.toLowerCase(Locale.ROOT)
                        .endsWith(".git") ? w.substring(0, w.length() - 4) : w);
                if (aisdlc.vcs.AdoLinks.validRepoName(name)) {
                    typed.add(name);
                } else {
                    bad.add(w);
                }
            }
            if (typed.isEmpty() || !bad.isEmpty()) {
                throw AisdlcException.usage("type the library's repo name, the same as its artifactId (several with commas)"
                        + (bad.isEmpty() ? "" : "; not a repo name: " + String.join(", ", bad)));
            }
            libs = ProjectLibraries.names(typed);
        } else {
            throw AisdlcException.usage("choose here, one of the libraries, or other");
        }
        ctx.record(STRUCTURE, AttemptLoop.detail("tier", libs.isEmpty() ? "one" : "two", "libraries", new ArrayList<>(libs),
                "how", "asked", "choice", c));
    }

    // ---- 2. the start ----

    /** Clones and starts the linked features this feature's requirements need; an answer when the developer must act. */
    Optional<Answer> startLinked(StepContext ctx) {
        FeatureState s = ctx.state();
        if (FeatureState.MODE_UNDERSTAND.equals(s.mode) || s.link != null) {
            return Optional.empty();
        }
        List<String> libs = ProjectLibraries.of(engine, ctx.feature());
        if (libs.isEmpty()) {
            return Optional.empty();
        }
        Set<String> needed = needed(ctx.feature(), libs);
        for (String lib : needed) {
            if (started(s, lib)) {
                continue;
            }
            Optional<Answer> a = start(ctx, lib);
            if (a.isPresent()) {
                return a;
            }
        }
        return Optional.empty();
    }

    /** The libraries a technical requirement of this feature names in its {@code Repo}. */
    Set<String> needed(String feature, List<String> libs) {
        Set<String> out = new LinkedHashSet<>();
        Path clar = engine.paths().clarificationsMd(feature);
        if (!Files.isRegularFile(clar)) {
            return out;
        }
        ClarificationsDoc doc = ClarificationsDoc.parse(TextFiles.normalizeNewlines(TextFiles.read(clar)));
        for (ClarificationsDoc.Item tr : doc.technical()) {
            String repo = tr.key("repo");
            for (String lib : libs) {
                if (names(repo, lib)) {
                    out.add(lib);
                }
            }
        }
        return out;
    }

    /** True when a TR's {@code Repo} value names {@code lib}: the value, its first word, or the last part of a path or URL. */
    static boolean names(String value, String lib) {
        if (value == null || value.isBlank()) {
            return false;
        }
        String v = value.replace("`", "").replace("\"", "").replace("'", "").strip().toLowerCase(Locale.ROOT);
        String l = lib.toLowerCase(Locale.ROOT);
        String first = v.split("\\s+")[0];
        for (String c : List.of(v, first, Links.lastSegment(first), Links.lastSegment(v))) {
            String x = c.endsWith(".git") ? c.substring(0, c.length() - 4) : c;
            if (x.equals(l)) {
                return true;
            }
        }
        return false;
    }

    private boolean started(FeatureState s, String lib) {
        for (FeatureState.HistoryEntry h : s.history) {
            if (STARTED.equals(h.event) && h.detail != null && lib.equals(h.detail.get("repo"))) {
                Object path = h.detail.get("path");
                Object name = h.detail.get("libraryFeature");
                if (path != null && Files.isRegularFile(Path.of(String.valueOf(path)).resolve(".aisdlc/local")
                        .resolve((name == null ? s.feature : String.valueOf(name)) + ".json"))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** The library's clone: {@code <parent folder>\<lib>}, or in the developer's folder for clones (D-090). */
    Path cloneFolder(String lib) {
        return SiblingClone.folderFor(engine.root(), lib, engine.cloneDir());
    }

    /** The feature in the library that is linked to {@code feature} of this repo, under any name. */
    private Optional<String> linkedIn(Engine lib0, String feature) {
        String here = Links.repoId(engine.root());
        for (String name : lib0.store().list()) {
            FeatureState other = lib0.store().read(name);
            if (other.link != null && feature.equals(other.link.homeFeature) && here.equals(other.link.homeRepoId)) {
                return Optional.of(name);
            }
        }
        return Optional.empty();
    }

    private Optional<Answer> start(StepContext ctx, String lib) {
        String feature = ctx.feature();
        Path folder = cloneFolder(lib);
        boolean existed = Files.exists(folder);
        SiblingClone.Result c = SiblingClone.ensure(engine.root(), aisdlc.core.ProcessRunner.system(),
                engine.config().getString("branches.remote", "origin"), lib, folder);
        switch (c.kind()) {
            case CLONED, FOUND -> {
            }
            case NO_REMOTE, NOT_ADO -> {
                return Optional.of(ctx.human("run-command", "git clone <address of " + lib + "> " + folder, "The API work "
                        + "of this feature belongs in " + lib + ", which has no clone at " + folder + ". " + c.problem()
                        + ", so aisdlc cannot build the library's address. Clone it there yourself, then " + GO_ON + "."));
            }
            case OTHER_FOLDER -> {
                return Optional.of(ctx.human("run-command", "aisdlc clone " + lib + " --into <another folder>", c.problem()
                        + ", so aisdlc cannot start the library's feature there. Move it away, then " + GO_ON + "."));
            }
            default -> {
                return Optional.of(ctx.human("run-command", "aisdlc clone " + lib, "The API work of this feature belongs "
                        + "in " + lib + ", but aisdlc could not clone it (" + Briefs.oneLine(c.problem()) + "). Check that the "
                        + "repo exists in Azure DevOps and that you can open it, then " + GO_ON + ". aisdlc creates no repos."));
            }
        }
        boolean cloned = c.kind() == SiblingClone.Kind.CLONED;
        Engine lib0 = new Engine(folder, engine.locations(), engine.clock(), engine.jar(), engine.userHome());
        Optional<String> linked = linkedIn(lib0, feature);
        if (linked.isPresent()) {
            record(ctx, lib, folder, false, null, "found", linked.get());
            return Optional.empty();
        }
        if (lib0.store().exists(feature)) {
            String other = feature + "-" + engine.root().getFileName();
            return Optional.of(ctx.human("run-command", "cd " + folder + "; aisdlc start " + other + " --linked-to "
                    + engine.root() + "#" + feature, lib + " already has a feature called " + feature + " that is not "
                    + "linked to this one. Start the library's feature yourself in " + folder + " under another name, "
                    + "linked to this one, for example with the command shown. Then " + GO_ON + ": aisdlc finds it."));
        }
        List<String> dirty = lib0.git().statusPorcelain();
        if (!dirty.isEmpty()) {
            return Optional.of(ctx.human("commit-or-stash", "git -C " + folder + " stash push --include-untracked", "The "
                    + "clone of " + lib + " at " + folder + " has changes (" + String.join(", ", dirty.subList(0,
                    Math.min(5, dirty.size()))) + "). Commit or stash them there; then aisdlc starts the library's feature."));
        }
        Base base = onLatestBase(ctx, lib0, folder, lib, !cloned && existed);
        if (base.answer() != null) {
            return Optional.of(base.answer());
        }
        Optional<String> moved = base.did();
        FeatureState home = ctx.state();
        try {
            if (FeatureState.MODE_QUICK.equals(home.mode) && home.quick != null) {
                StartService starter = new StartService(lib0);
                Path description = lib0.root().resolve(starter.prepareQuick(feature));
                TextFiles.write(description, (home.quick.description == null ? feature : home.quick.description) + "\n");
                starter.start(feature, FeatureState.MODE_QUICK, description,
                        Boolean.FALSE.equals(home.quick.apiChange) ? "no" : "yes", engine.root() + "#" + feature);
            } else {
                new StartService(lib0).start(feature, FeatureState.MODE_FULL, null, null, engine.root() + "#" + feature);
            }
        } catch (AisdlcException e) {
            return Optional.of(ctx.stop(Answer.STOP_CHECK_FAILED, "aisdlc could not start the library's feature in " + folder
                    + ".", Briefs.oneLine(e.getMessage()), null, List.of("cd " + folder + "; aisdlc start " + feature
                    + " --linked-to " + engine.root() + "#" + feature)));
        }
        String contract = pinContract(ctx, lib0, feature);
        new GatherInputs(lib0).done(feature);
        boolean atPlan = fromHome(ctx, lib0, feature, lib);
        record(ctx, lib, folder, cloned, contract, "started", feature);
        ctx.warn("The API work of this feature belongs in " + lib + ". aisdlc " + (cloned ? "cloned it into " : "found its "
                + "clone at ") + folder + (moved.map(m -> ", " + m).orElse("")) + ", and started the linked feature " + feature
                + " there" + (contract == null ? "" : ", with the same contract") + ". " + (atPlan ? "The grilling here "
                + "covered it, so it starts at its plan, from this feature's record; you approve its plan and its PRs there."
                : "It runs its own stages, from this feature's record.") + " Build it from its own page in the web UI; in a "
                + "terminal, open a new Copilot CLI session in " + folder + " and type /aisdlc:next there. The tasks here wait "
                + "for its phases.");
        return Optional.empty();
    }

    // ---- one grilling for both (D-089) ----

    /**
     * The library's feature starts at its plan: its {@code clarifications.md} is this feature's record
     * ({@link #libraryRecord}), and its stages 1 to 5 are skipped with the reason. False when this feature has no record
     * yet, so the library's feature runs its own stages as before.
     */
    private boolean fromHome(StepContext ctx, Engine lib0, String feature, String lib) {
        String record = libraryRecord(ctx.feature(), feature, lib);
        if (record == null) {
            return false;
        }
        TextFiles.write(lib0.paths().clarificationsMd(feature), record);
        String repo = String.valueOf(engine.root().getFileName());
        String reason = "grilled in " + ctx.feature() + " of " + repo + ": one grilling for both repos";
        String at = lib0.clock().iso();
        List<Integer> skipped = new ArrayList<>();
        lib0.store().update(feature, st -> {
            for (int stage = 1; stage <= 5; stage++) {
                int k = stage;
                if (st.skipped.stream().noneMatch(x -> x.stage == k)) {
                    st.skipped.add(new FeatureState.Skip(k, reason, at));
                    skipped.add(k);
                }
            }
            st.record(lib0.clock(), FROM_HOME, AttemptLoop.detail("home", engine.root() + "#" + ctx.feature(), "skipped",
                    new ArrayList<>(skipped)));
        });
        return true;
    }

    /** True when a feature (in the library) started at its plan from its application's record. */
    static boolean fromHome(FeatureState s) {
        return s.history.stream().anyMatch(h -> FROM_HOME.equals(h.event));
    }

    /**
     * This feature's {@code clarifications.md}, for the library's feature: the whole record (the library builds the whole
     * API), titled for {@code libFeature}. A technical requirement whose {@code Repo} names {@code lib} loses that line,
     * so the library's plan covers it; one with no {@code Repo} is this repo's, and gets {@code Repo: <this repo>}, so the
     * library's plan leaves it. Null when this feature has no record.
     */
    String libraryRecord(String feature, String libFeature, String lib) {
        Path clar = engine.paths().clarificationsMd(feature);
        if (!Files.isRegularFile(clar)) {
            return null;
        }
        String repo = String.valueOf(engine.root().getFileName());
        List<String> out = new ArrayList<>();
        boolean inTr = false;
        boolean hasRepo = false;
        boolean intro = false;
        for (String line : TextFiles.normalizeNewlines(TextFiles.read(clar)).split("\n", -1)) {
            boolean heading = line.startsWith("#");
            if (heading && inTr && !hasRepo) {
                closeTr(out, repo);
            }
            if (heading) {
                inTr = line.matches("^###\\s+TR-\\d+\\s*:.*");
                hasRepo = false;
            }
            if (line.startsWith("# ") && !intro) {
                out.add("# Clarifications: " + libFeature);
                out.add("");
                out.add("This record is the one of feature " + feature + " in " + repo + ", grilled there once for both repos. "
                        + "The technical requirements without a Repo line are this repo's; one with a Repo line belongs to "
                        + "another repo, and this plan leaves it.");
                intro = true;
                continue;
            }
            if (inTr && line.matches("^\\s*-\\s*Repo\\s*:.*")) {
                hasRepo = true;
                String value = line.substring(line.indexOf(':') + 1).strip();
                if (names(value, lib)) {
                    continue;
                }
            }
            out.add(line);
        }
        if (inTr && !hasRepo) {
            closeTr(out, repo);
        }
        return String.join("\n", out).stripTrailing() + "\n";
    }

    /** Adds {@code - Repo: <repo>} at the end of the technical requirement just read, before its blank lines. */
    private static void closeTr(List<String> out, String repo) {
        int at = out.size();
        while (at > 0 && out.get(at - 1).isBlank()) {
            at--;
        }
        out.add(at, "- Repo: " + repo);
    }

    /** What {@link #onLatestBase} did, for the developer; or the answer when the developer must act. */
    private record Base(Optional<String> did, Answer answer) {
    }

    /**
     * Puts the clone on its base branch, up to date (review W8): an existing clone is fetched first; the base branch is
     * made from the remote's when it is not local; a local base branch moves only by a fast-forward.
     */
    private Base onLatestBase(StepContext ctx, Engine lib0, Path folder, String lib, boolean fetch) {
        String base = lib0.config().getString("branches.base", "main");
        String remote = lib0.config().getString("branches.remote", "origin");
        GitCli there = new GitCli(folder, aisdlc.core.ProcessRunner.system());
        List<String> did = new ArrayList<>();
        if (fetch) {
            var f = there.run("fetch", "-q", remote, "+refs/heads/" + base + ":refs/remotes/" + remote + "/" + base);
            if (!f.ok()) {
                ctx.warn("aisdlc could not fetch " + base + " of " + lib + " (" + Briefs.oneLine(GitCli.message(f)) + "); the "
                        + "library's feature starts from what the clone has.");
            }
        }
        String current = lib0.git().currentBranch();
        boolean local = lib0.git().branchExists(base);
        boolean tracked = there.trackingTip(remote, base).isPresent();
        if (!local && !tracked) {
            return new Base(Optional.empty(), ctx.human("switch-branch", "git -C " + folder + " switch " + base, "The clone "
                    + "of " + lib + " has no branch " + base + " (branches.base), here or on " + remote + ". Make it, or set "
                    + "branches.base in the library's .aisdlc/config.yaml; then " + GO_ON + "."));
        }
        if (!base.equals(current)) {
            var co = local ? there.run("checkout", "-q", base) : there.run("checkout", "-q", "-b", base, "--track", remote + "/" + base);
            if (!co.ok()) {
                return new Base(Optional.empty(), ctx.human("switch-branch", "git -C " + folder + " switch " + base, "The "
                        + "clone of " + lib + " is on " + current + ", and aisdlc could not switch it to " + base + " ("
                        + Briefs.oneLine(GitCli.message(co)) + "). Switch it yourself; then " + GO_ON + "."));
            }
            did.add("switched it from " + current + " to " + base);
        }
        if (local && tracked) {
            String here = there.branchTip(base).orElse("");
            String theirs = there.trackingTip(remote, base).orElse("");
            if (!here.equals(theirs)) {
                var ff = there.run("merge", "-q", "--ff-only", remote + "/" + base);
                if (ff.ok()) {
                    did.add("brought " + base + " up to date with " + remote);
                } else {
                    ctx.warn("The clone's " + base + " has commits that " + remote + "/" + base + " does not have, so aisdlc "
                            + "did not move it. The library's feature starts from it as it is.");
                }
            }
        }
        return new Base(did.isEmpty() ? Optional.empty() : Optional.of(String.join(" and ", did)), null);
    }

    /** Pins this feature's contract in the library's feature: the effective one when there is one, else the pinned one. */
    private String pinContract(StepContext ctx, Engine lib0, String feature) {
        FeatureState s = ctx.state();
        if (s.contract == null || s.contract.name == null) {
            return null;
        }
        String name = s.contract.name;
        Path effective = engine.paths().contractDir().resolve(name + ".effective.yaml");
        Path pinned = engine.paths().contractFile(name);
        Path from = Files.isRegularFile(effective) ? effective : pinned;
        if (!Files.isRegularFile(from)) {
            return null;
        }
        try {
            new HumanActions(lib0).contractPin(feature, from, name);
            return engine.paths().rel(from);
        } catch (AisdlcException e) {
            ctx.warn("aisdlc could not pin the contract in the library's feature (" + Briefs.oneLine(e.getMessage())
                    + "). Pin it there by hand: aisdlc contract pin " + from);
            return null;
        }
    }

    private void record(StepContext ctx, String lib, Path folder, boolean cloned, String contract, String how,
            String libraryFeature) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("repo", lib);
        d.put("path", folder.toString());
        d.put("feature", ctx.feature());
        d.put("libraryFeature", libraryFeature);
        d.put("cloned", cloned);
        d.put("how", how);
        if (contract != null) {
            d.put("contract", contract);
        }
        ctx.record(STARTED, d);
    }
}
