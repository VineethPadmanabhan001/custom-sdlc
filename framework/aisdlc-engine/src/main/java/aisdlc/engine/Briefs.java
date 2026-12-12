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
            throw AisdlcException.usage("cannot tell which model " + agentName + " runs on: the platform maps no tier for it "
                    + "and its agent file was not found under <platform home>/plugin/agents/");
        }
        return model;
    }

    private String fileModel(String agentName) {
        Path home = engine.locations().platformHome();
        if (home == null) {
            return null;
        }
        int colon = agentName.lastIndexOf(':');
        String bare = colon >= 0 ? agentName.substring(colon + 1) : agentName;
        for (String name : List.of(bare + ".agent.md", bare + ".md")) {
            Path f = home.resolve("plugin").resolve("agents").resolve(name);
            if (Files.isRegularFile(f)) {
                Matcher m = MODEL.matcher(TextFiles.read(f));
                if (m.find()) {
                    return m.group(1);
                }
            }
        }
        return null;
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
        if (extra != null) {
            v.putAll(extra);
        }
        return render(template, v);
    }

    /** Slice 1a's form of {@link #write1a} without extras. */
    String write(String template, String feature, int round, List<String> failures) {
        return write1a(template, feature, round, failures, null);
    }

    private Map<String, String> common(String feature) {
        Map<String, String> v = new LinkedHashMap<>();
        v.put("instructions", instructions());
        v.put("feature", feature);
        v.put("featureDir", engine.featureRel(feature).replaceAll("/$", ""));
        return v;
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
        if (!Files.isRegularFile(engine.paths().questionsJson(feature))) {
            return "(none)";
        }
        QuestionService svc = engine.questions(feature);
        List<String> lines = new ArrayList<>();
        for (Question q : svc.all()) {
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
