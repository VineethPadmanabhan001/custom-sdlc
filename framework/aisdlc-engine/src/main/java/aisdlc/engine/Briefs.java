package aisdlc.engine;

import aisdlc.contract.Finding;
import aisdlc.contract.FindingsFile;
import aisdlc.core.AisdlcException;
import aisdlc.core.Ids;
import aisdlc.core.ModelResolver;
import aisdlc.core.Paths;
import aisdlc.core.TextFiles;
import aisdlc.ingest.DesignModel;
import aisdlc.questions.Question;
import aisdlc.questions.QuestionService;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Writes an agent's brief from a template (DD-19) and finds the agent's model.
 *
 * <p>Every brief has 1a's {@code {{instructions}}}, {@code {{feature}}} and {@code {{featureDir}}}; each package adds
 * the placeholders of its templates (spec section 8.12) through {@link #write(String, String, Map)}. A rendered brief
 * that still holds a placeholder is a bug.
 */
public final class Briefs {

    private static final Pattern MODEL = Pattern.compile("(?m)^model:[ \\t]*(\\S+)[ \\t]*$");

    private final Engine engine;

    Briefs(Engine engine) {
        this.engine = engine;
    }

    /** The model for an agent: the platform's mapping, else the {@code model} line of the agent file in the plugin folder. */
    public String model(String agentName) {
        ModelResolver resolver = new ModelResolver(engine.config());
        String fromFile = fileModel(agentName);
        String model = resolver.resolve(agentName, fromFile);
        if (model == null || model.isBlank()) {
            String where = platformAgent(agentName) ? "<platform home>/plugin/agents/"
                    : "the agents/ folder of plugin " + prefixOf(agentName) + " (the team kit's plugin/, or <user home>/plugins/"
                    + prefixOf(agentName) + "/)";
            throw AisdlcException.usage("cannot tell which model " + agentName + " runs on: the platform maps no tier for it "
                    + "and its agent file was not found under " + where);
        }
        return model;
    }

    /** The plugin prefix of an agent name ({@code team-x} of {@code team-x:asker}); null when it has none. */
    private static String prefixOf(String agentName) {
        int colon = agentName.lastIndexOf(':');
        return colon > 0 ? agentName.substring(0, colon) : null;
    }

    /** True for an agent of the platform's own plugin: no prefix, or {@code aisdlc:}. */
    private static boolean platformAgent(String agentName) {
        String prefix = prefixOf(agentName);
        return prefix == null || PLATFORM_PLUGIN.equals(prefix);
    }

    /** The platform plugin's name, the prefix of its agents. */
    static final String PLATFORM_PLUGIN = "aisdlc";

    private static final Pattern PLUGIN_NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*");

    /**
     * The {@code model} line of the agent's file: in the platform plugin for a platform agent; for a team agent (DD-13),
     * in the plugin its prefix names (A17): the team kit's {@code plugin/} when its {@code plugin.json} has that name, else
     * the rendered copy in {@code <user home>/plugins/<prefix>/}.
     */
    private String fileModel(String agentName) {
        int colon = agentName.lastIndexOf(':');
        String bare = colon >= 0 ? agentName.substring(colon + 1) : agentName;
        List<Path> dirs = new ArrayList<>();
        if (platformAgent(agentName)) {
            Path home = engine.locations().platformHome();
            if (home != null) {
                dirs.add(home.resolve("plugin").resolve("agents"));
            }
        } else {
            String prefix = prefixOf(agentName);
            if (!PLUGIN_NAME.matcher(prefix).matches() || prefix.contains("..")) {
                return null;
            }
            Path team = engine.locations().teamDir();
            if (team != null) {
                Path plugin = Files.isDirectory(team.resolve("plugin")) ? team.resolve("plugin") : team;
                if (prefix.equals(pluginName(plugin))) {
                    dirs.add(plugin.resolve("agents"));
                }
            }
            Path user = engine.locations().userHome();
            if (user != null) {
                dirs.add(aisdlc.core.UserHome.of(user).pluginDir(prefix).resolve("agents"));
            }
        }
        for (Path dir : dirs) {
            for (String name : List.of(bare + ".agent.md", bare + ".md")) {
                Path f = dir.resolve(name);
                if (Files.isRegularFile(f)) {
                    Matcher m = MODEL.matcher(TextFiles.read(f));
                    if (m.find()) {
                        return m.group(1);
                    }
                }
            }
        }
        return null;
    }

    /** The {@code name} in a plugin folder's {@code plugin.json}; null when it cannot be read. */
    private static String pluginName(Path plugin) {
        Path json = plugin.resolve("plugin.json");
        if (!Files.isRegularFile(json)) {
            return null;
        }
        try {
            com.fasterxml.jackson.databind.JsonNode n = aisdlc.core.Json.parse(TextFiles.read(json));
            return n == null || !n.hasNonNull("name") ? null : n.get("name").asText();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * Renders {@code briefs/<template>.md} into {@code .aisdlc/local/briefs/<random>.md}, with the common placeholders
     * ({@code instructions}, {@code feature}, {@code featureDir}) and {@code extra}; a value in {@code extra} wins.
     *
     * @return the brief's path relative to the repo root
     */
    public String write(String template, String feature, Map<String, String> extra) {
        Map<String, String> v = common(feature);
        if (extra != null) {
            v.putAll(extra);
        }
        return render(template, v);
    }

    /**
     * Slice 1a's briefs (grill-round, clarify): the common placeholders plus {@code round}, {@code designChunks},
     * {@code findings}, {@code answeredQuestions} and {@code failures}, then {@code extra}.
     */
    String write1a(String template, String feature, int round, List<String> failures, Map<String, String> extra) {
        Map<String, String> v = common(feature);
        v.put("round", String.valueOf(round));
        v.put("designChunks", designChunks(feature));
        v.put("findings", findings(feature));
        v.put("answeredQuestions", questions(feature, template.contains("clarify")));
        v.put("failures", failures == null || failures.isEmpty() ? "(none)" : bullets(failures));
        v.put("changedChunks", "(none)"); // a grill round after a re-ingest names the changed chunks (A13)
        v.put("inputChunks", ""); // slice 2: the functional run's optional section of extra documents
        v.put("technicalRecord", ""); // slice 2: the clarify brief's technical sections, only with technical sources
        v.put("technicalInputs", "");
        if (extra != null) {
            v.putAll(extra);
        }
        return render(template, v);
    }

    // ---- slice 2: the two grilling tracks (DD-27) ----

    /**
     * The functional run's brief: 1a's {@code grill-round}, with the chunk index of the extra documents of kind
     * functional or both as one optional section ({@code inputChunks}), empty when there are none, so a feature without
     * them gets the brief it got before slice 2. Answered questions are the functional track's only.
     */
    String writeFunctional(String feature, int round, Map<String, String> extra) {
        Map<String, String> v = new LinkedHashMap<>();
        List<String> chunks = inputChunks(feature, "functional");
        v.put("inputChunks", chunks.isEmpty() ? "" : "\n\nOther documents (kind functional or both). Read each chunk that "
                + "bears on the feature:\n\n" + bullets(chunks));
        if (hasTechnicalQuestions(feature)) {
            v.put("answeredQuestions", questions(feature, false, aisdlc.questions.Question.FUNCTIONAL));
        }
        if (extra != null) {
            v.putAll(extra);
        }
        return write1a("grill-round", feature, round, null, v);
    }

    /**
     * The technical run's brief ({@code grill-technical}): the notes in full, the chunk index of the technical and both
     * documents, the design's chunk index, every functional question (so none is asked again), the answered technical
     * questions, and the knowledge and the dependency map once they exist (slice 2 steps 3 and 4).
     */
    String writeTechnical(String feature, int round) {
        Map<String, String> v = new LinkedHashMap<>();
        v.put("notes", notes(feature));
        v.put("technicalChunks", bullets(inputChunks(feature, "technical")));
        v.put("functionalQuestions", functionalQuestions(feature));
        v.put("answeredQuestions", questions(feature, false, aisdlc.questions.Question.TECHNICAL));
        v.putAll(new KnowledgeBriefs(engine).technical(feature)); // slice 2, DD-28: the matched skills' Questions
        v.put("depsMap", new DepsSteps(engine).briefLine()); // slice 2, DD-29: the map's path, for check 5
        return write1a("grill-technical", feature, round, null, v);
    }

    /** The active notes in full, each under its ID; {@code (none)} without notes. */
    String notes(String feature) {
        List<aisdlc.questions.Notes.Note> active = aisdlc.questions.Notes.load(engine.root(), feature).active();
        if (active.isEmpty()) {
            return "(none)";
        }
        StringBuilder sb = new StringBuilder();
        for (aisdlc.questions.Notes.Note n : active) {
            if (sb.length() > 0) {
                sb.append("\n\n");
            }
            sb.append("### ").append(n.id()).append(" (").append(n.source()).append(", ").append(n.addedAt()).append(")\n\n")
                    .append(n.text().strip());
        }
        return sb.toString();
    }

    /**
     * The clarify brief's slice 2 values (DD-27): with a technical source, the {@code ## Technical requirements} section
     * to write and the notes and technical documents to read; without one, both empty, so the brief is as before.
     */
    Map<String, String> technicalRecord(String feature) {
        Map<String, String> v = new LinkedHashMap<>();
        v.putAll(new KnowledgeBriefs(engine).clarify(feature)); // slice 2, DD-28: ## Knowledge applied, with matches
        if (!new KnowledgeLayers(engine).technicalSources(feature, true).any()) {
            v.put("technicalRecord", "");
            v.put("technicalInputs", "");
            return v;
        }
        v.put("technicalRecord", "\n- `## Technical requirements`: items `### TR-01: statement`. Keys: `Statement`, `Source` (a "
                + "note `DN-001`, a document chunk `<source>/<chunk>`, `skill <id>` or `dependency <group:artifact>`), "
                + "`Status` (`agreed`, `assumption` or `open`), `Answerer` (when the status is not `agreed`), `Questions`, "
                + "and `Repo` (only for work in another repo). Trace every note below to a TR.");
        List<String> chunks = inputChunks(feature, "technical");
        v.put("technicalInputs", "\n\nThe developer's notes (each one must be traced to a technical requirement):\n\n"
                + notes(feature) + "\n\nTechnical documents (kind technical or both):\n\n" + bullets(chunks));
        return v;
    }

    /** One line per chunk of the extra sources feeding a track: {@code `path`: heading (id, status)}. */
    List<String> inputChunks(String feature, String track) {
        List<String> lines = new ArrayList<>();
        for (aisdlc.ingest.InputModel.Source s : aisdlc.ingest.InputModel.load(engine.root(), feature)) {
            boolean f = "functional".equals(s.kind()) || "both".equals(s.kind());
            boolean t = "technical".equals(s.kind()) || "both".equals(s.kind());
            if ("functional".equals(track) ? !f : !t) {
                continue;
            }
            for (aisdlc.ingest.InputModel.Chunk c : s.chunks()) {
                lines.add("`" + c.file() + "`: " + c.heading() + " (" + c.id() + ", " + s.format() + ", " + c.status() + ")");
            }
        }
        return lines;
    }

    private boolean hasTechnicalQuestions(String feature) {
        if (!Files.isRegularFile(engine.paths().questionsJson(feature))) {
            return false;
        }
        return engine.questions(feature).all().stream()
                .anyMatch(q -> aisdlc.questions.Question.TECHNICAL.equals(q.track()));
    }

    /** Every functional question, answered or not, one line each, so the technical run asks none of them again. */
    private String functionalQuestions(String feature) {
        if (!Files.isRegularFile(engine.paths().questionsJson(feature))) {
            return "(none)";
        }
        List<String> lines = new ArrayList<>();
        for (Question q : engine.questions(feature).all()) {
            if (aisdlc.questions.Question.FUNCTIONAL.equals(q.track())) {
                lines.add(q.id + " [" + q.status + "; for " + q.answerer + "] " + oneLine(q.question));
            }
        }
        return bullets(lines);
    }

    /** Slice 1a's form of {@link #write1a} without extras. */
    String write(String template, String feature, int round, List<String> failures) {
        return write1a(template, feature, round, failures, null);
    }

    private Map<String, String> common(String feature) {
        Map<String, String> v = new LinkedHashMap<>();
        v.put("instructions", instructions() + layout(feature));
        v.put("feature", feature);
        v.put("featureDir", engine.featureRel(feature).replaceAll("/$", ""));
        // slice 2 (DD-28): what a brief carries of the knowledge base, empty unless its stage gives it
        v.put(KnowledgeBriefs.KNOWLEDGE, "");
        v.put(KnowledgeBriefs.RECORD, "");
        v.put(KnowledgeBriefs.INPUTS, "");
        v.put(KnowledgeBriefs.SOURCES, "");
        return v;
    }

    /** What every brief says about a library repo (the user, 2026-12-24); empty for an application or an unknown layout. */
    static final String LIBRARY_TEXT = """

            ## This project is an API library

            This repo is an API library. A lightweight Spring Boot application elsewhere takes it as a dependency. All the \
            code of the API and all its tests belong in this repo.

            - Put the controllers, the services and their configuration in `src/main/java`.
            - Never add a class with `@SpringBootApplication` to `src/main/java`. The only one is in `src/test/java`, and the \
            tests start the application from it.
            - If there is no such class yet, create one in `src/test/java`, in the API's base package, for the tests.
            - Do not add code to start or package an application, such as a `main` method in `src/main/java` or the Spring Boot \
            plugin's `repackage` goal.
            """;

    /**
     * The library paragraph for a library whose skeleton has an application class in {@code src/main/java}: a repo the
     * code reads as an application, which an application's feature started as its library (DD-34).
     */
    static final String LIBRARY_WITH_APP_TEXT = """

            ## This project is an API library

            This repo is an API library. A lightweight Spring Boot application elsewhere takes it as a dependency. All the \
            code of the API and all its tests belong in this repo.

            - Put the controllers, the services and their configuration in `src/main/java`.
            - This repo has an application class in `src/main/java`, probably from the project's skeleton. Leave it where \
            it is unless a requirement says to move it, and add no other class with `@SpringBootApplication`.
            - Do not add packaging, such as the Spring Boot plugin's `repackage` goal, unless the repo has it already.
            """;

    /**
     * The paragraph on the repo's layout ({@code project.layout}, or what the code shows; DD-34's libraries). A feature
     * an application started as its library gets the library paragraph unless {@code project.layout} says otherwise,
     * also when the code reads as an application (a CI skeleton with its application class in {@code src/main/java}).
     */
    private String layout(String feature) {
        aisdlc.core.ProjectLayout layout = aisdlc.core.ProjectLayout.of(engine.root(), engine.config());
        String set = engine.config().getString(aisdlc.core.ProjectLayout.KEY, "auto");
        boolean explicit = set != null && List.of("library", "application").contains(set.strip().toLowerCase(java.util.Locale.ROOT));
        if (layout == aisdlc.core.ProjectLayout.LIBRARY) {
            return LIBRARY_TEXT.stripTrailing();
        }
        if (!explicit && new Links(engine).linkedAsLibrary(feature)) {
            return (layout == aisdlc.core.ProjectLayout.APPLICATION ? LIBRARY_WITH_APP_TEXT : LIBRARY_TEXT).stripTrailing();
        }
        List<String> libs = ProjectLibraries.of(engine, feature);
        if (libs.isEmpty()) {
            return "";
        }
        String names = "`" + String.join("`, `", libs) + "`";
        return "\n\n## This application keeps its APIs in a library\n\nThe code and all the tests of this application's "
                + "APIs belong in " + names + ", not in this repo. aisdlc works on " + (libs.size() == 1 ? "that repo" : "those repos")
                + " as a linked feature. In this repo, change only the dependency on the library, its wiring, and a smoke "
                + "test that the application starts with it.";
    }

    private String render(String template, Map<String, String> v) {
        Paths paths = engine.paths();
        String text = engine.templates().render("briefs/" + template + ".md", v);
        Path file = paths.briefFile(Ids.briefId());
        TextFiles.write(file, text);
        return paths.rel(file);
    }

    /**
     * The instructions a brief inlines, in order: the platform's, then {@code instructions/standards.instructions.md}
     * of the platform home with its front matter dropped (O-14), then each of the team kit's.
     */
    public String instructions() {
        List<String> parts = new ArrayList<>();
        Path platform = engine.locations().platformFile("instructions/platform.instructions.md");
        if (platform != null && Files.isRegularFile(platform)) {
            parts.add(TextFiles.read(platform).strip());
        }
        Path standards = engine.locations().platformFile("instructions/standards.instructions.md");
        if (standards != null && Files.isRegularFile(standards)) {
            String text = dropFrontMatter(TextFiles.read(standards)).strip();
            if (!text.isEmpty()) {
                parts.add(text);
            }
        }
        Path team = engine.locations().teamFile("instructions");
        if (team != null && Files.isDirectory(team)) {
            try (Stream<Path> s = Files.list(team)) {
                for (Path p : s.filter(x -> x.getFileName().toString().endsWith(".instructions.md")).sorted().toList()) {
                    parts.add(TextFiles.read(p).strip());
                }
            } catch (IOException e) {
                throw AisdlcException.internal("cannot read " + team + ": " + e.getMessage(), e);
            }
        }
        return String.join("\n\n", parts);
    }

    private String designChunks(String feature) {
        Path dir = engine.paths().featureDir(feature);
        if (!Files.isRegularFile(engine.paths().designManifest(feature))) {
            return "(the design has not been ingested)";
        }
        DesignModel model = DesignModel.load(dir);
        List<String> lines = new ArrayList<>();
        for (DesignModel.Chunk c : model.chunks()) {
            lines.add("`" + engine.paths().rel(c.file()) + "`: " + c.heading() + " (" + c.status() + ")");
        }
        return bullets(lines);
    }

    private String findings(String feature) {
        FindingsFile f = FindingsFile.read(engine.paths().findingsJson(feature));
        if (f == null) {
            return "(the contract check has not run)";
        }
        List<String> lines = new ArrayList<>();
        for (Finding x : f.findings) {
            if (Finding.OPEN.equals(x.status)) {
                String chunk = x.design == null || x.design.chunk == null ? "" : " [chunk " + x.design.chunk
                        + (x.design.rowKey == null ? "" : ", row " + x.design.rowKey) + "]";
                lines.add(x.id + " (" + x.kind + ")" + chunk + ": " + oneLine(x.message));
            }
        }
        return lines.isEmpty() ? "(no open findings)" : bullets(lines);
    }

    /**
     * For a grilling round: the questions with a recorded answer. For the clarifications record: every question that
     * has an answer or a status other than open.
     */
    private String questions(String feature, boolean all) {
        return questions(feature, all, null);
    }

    /** As {@link #questions(String, boolean)}, for one track only when {@code track} is given (slice 2). */
    private String questions(String feature, boolean all, String track) {
        if (!Files.isRegularFile(engine.paths().questionsJson(feature))) {
            return "(none)";
        }
        QuestionService svc = engine.questions(feature);
        List<String> lines = new ArrayList<>();
        for (Question q : svc.all()) {
            if (track != null && !track.equals(q.track())) {
                continue;
            }
            boolean answered = q.answer != null;
            if (!answered && !(all && !Question.OPEN.equals(q.status))) {
                continue;
            }
            StringBuilder sb = new StringBuilder();
            sb.append(q.id).append(" [status: ").append(q.status);
            if (answered && Question.OPEN.equals(q.status)) {
                sb.append(", not set yet");
            }
            sb.append("; for ").append(q.answerer).append(q.blocking ? "; blocking" : "").append("; stakes ").append(q.stakes)
                    .append("] ").append(oneLine(q.question));
            sb.append("\n  Recommended: ").append(oneLine(q.recommended));
            if (answered) {
                sb.append("\n  Answer (").append(q.answer.by).append(", ").append(q.answer.source).append("): ")
                        .append(oneLine(q.answer.text));
            }
            if (!q.refs.chunks.isEmpty()) {
                sb.append("\n  Chunks: ").append(String.join(", ", q.refs.chunks));
            }
            if (!q.refs.findings.isEmpty()) {
                sb.append("\n  Findings: ").append(String.join(", ", q.refs.findings));
            }
            if (q.refs.notes != null && !q.refs.notes.isEmpty()) {
                sb.append("\n  Notes: ").append(String.join(", ", q.refs.notes));
            }
            if (q.statusNote != null) {
                sb.append("\n  Note: ").append(oneLine(q.statusNote));
            }
            lines.add(sb.toString());
        }
        return lines.isEmpty() ? "(none)" : bullets(lines);
    }

    /** The text without a leading YAML front matter block ({@code ---} ... {@code ---}). */
    static String dropFrontMatter(String text) {
        String t = TextFiles.normalizeNewlines(text);
        if (!t.startsWith("---\n")) {
            return t;
        }
        int end = t.indexOf("\n---", 3);
        if (end < 0) {
            return t;
        }
        int after = t.indexOf('\n', end + 4);
        return after < 0 ? "" : t.substring(after + 1);
    }

    /** Lines as a Markdown bullet list ({@code - } per line); {@code (none)} for an empty list. */
    public static String bullets(List<String> lines) {
        if (lines == null || lines.isEmpty()) {
            return "(none)";
        }
        return bulletsRaw(lines);
    }

    private static String bulletsRaw(List<String> lines) {
        StringBuilder sb = new StringBuilder();
        for (String l : lines) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append("- ").append(l);
        }
        return sb.toString();
    }

    /** The text on one line: line breaks and the spaces around them folded into one space. */
    public static String oneLine(String s) {
        return s == null ? "" : s.replaceAll("\\s*\\R\\s*", " ").strip();
    }
}
