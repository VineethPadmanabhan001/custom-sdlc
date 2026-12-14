package aisdlc.evals.parity;

import aisdlc.copilot.PermissionAsk;
import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.evals.sdk.AllowList;
import aisdlc.questions.QuestionRules;
import aisdlc.questions.QuestionsFile;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * One graded eval run of one route, read from its output folder (slice 1c, 12.3). What it reads:
 *
 * <ul>
 *   <li>{@code report.json}: the grader's report (recall, questions matching neither an issue nor a deviation, the models
 *       the cost reader found);</li>
 *   <li>{@code run/}: {@code questions.json}, {@code state.json}, {@code brief.md}, {@code workspace.txt},
 *       {@code tools.jsonl} (see {@code RunSnapshot});</li>
 *   <li>SDK runs only: {@code usage.json}, {@code permissions.jsonl}.</li>
 * </ul>
 *
 * Everything is read tolerantly: a file that is missing or wrong is kept as a problem, which the shape check reports, so one bad
 * run never hides the others.
 */
final class ParityRun {

    /** The grader's figures. */
    record Graded(double recall, int neither, List<String> models) {
    }

    /** A refused call: from the SDK route's permission log or the CLI route's file guard log. */
    record Refusal(String by, String kind, String command, String path, String reason) {
    }

    final String route;
    final String name;
    final Path dir;
    /** Null when {@code report.json} is missing or unreadable. */
    Graded graded;
    final List<String> problems = new ArrayList<>();
    /** Null when {@code run/questions.json} is missing or unreadable. */
    QuestionsFile questions;
    /** The state file's tree; null when missing. */
    JsonNode state;
    String brief;
    String workspace;
    /** SDK only: the usage.json sessions. */
    JsonNode usageSessions;
    final List<Refusal> guardRefusals = new ArrayList<>();
    /** SDK only: the allow list's refusals; null for a route that cannot show them. */
    List<Refusal> listRefusals;

    private ParityRun(String route, Path dir) {
        this.route = route;
        this.name = dir.getFileName() == null ? dir.toString() : dir.getFileName().toString();
        this.dir = dir;
    }

    /** The runs under {@code root}: the folder itself when it holds {@code report.json}, else each subfolder that does. */
    static List<ParityRun> readAll(String route, Path root) {
        return readAll(route, root, false);
    }

    /**
     * As {@link #readAll(String, Path)}; with {@code keepUngraded} a subfolder with no {@code report.json} is a run too (one that
     * could not be graded, which counts as failed, 12.4): it is read as far as it goes and its missing report is a problem.
     */
    static List<ParityRun> readAll(String route, Path root, boolean keepUngraded) {
        if (!Files.isDirectory(root)) {
            throw AisdlcException.usage("the " + route + " folder does not exist: " + root);
        }
        List<Path> dirs = new ArrayList<>();
        if (Files.isRegularFile(root.resolve("report.json"))) {
            dirs.add(root);
        } else {
            try (Stream<Path> s = Files.list(root)) {
                s.filter(Files::isDirectory).filter(d -> keepUngraded || Files.isRegularFile(d.resolve("report.json")))
                        .sorted().forEach(dirs::add);
            } catch (IOException e) {
                throw AisdlcException.internal("cannot read " + root + ": " + e.getMessage(), e);
            }
        }
        List<ParityRun> runs = new ArrayList<>();
        for (Path d : dirs) {
            runs.add(read(route, d));
        }
        return runs;
    }

    static ParityRun read(String route, Path dir) {
        ParityRun r = new ParityRun(route, dir);
        r.readReport();
        Path run = dir.resolve("run");
        r.readQuestions(run.resolve("questions.json"));
        r.state = r.readTree(run.resolve("state.json"), "run/state.json");
        r.brief = r.readText(run.resolve("brief.md"));
        r.workspace = r.readText(run.resolve("workspace.txt"));
        if (r.workspace != null) {
            r.workspace = r.workspace.strip();
        }
        if ("sdk".equals(route)) {
            JsonNode usage = r.readTree(dir.resolve("usage.json"), "usage.json");
            r.usageSessions = usage == null ? null : usage.path("sessions");
            r.readPermissions(dir.resolve("permissions.jsonl"));
        }
        // m12: the file guard's log, on both routes. On the SDK route the runner's tool gate denies without a permission
        // request, so a denial shows only here (when the plugin's hook wrote the log); permissions.jsonl never holds it.
        r.readToolLog(run.resolve("tools.jsonl"));
        return r;
    }

    private void readReport() {
        JsonNode report = readTree(dir.resolve("report.json"), "report.json");
        if (report == null) {
            return;
        }
        JsonNode s = report.path("summary");
        if (!s.path("recall").isNumber()) {
            problems.add("report.json has no summary.recall");
            return;
        }
        List<String> models = new ArrayList<>();
        for (JsonNode m : report.path("cost").path("models")) {
            models.add(m.asText());
        }
        graded = new Graded(s.path("recall").asDouble(), s.path("questionsMatchingNeither").asInt(0), models);
    }

    private void readQuestions(Path file) {
        if (!Files.isRegularFile(file)) {
            problems.add("run/questions.json is missing");
            return;
        }
        try {
            questions = Json.read(file, QuestionsFile.class);
        } catch (RuntimeException e) {
            problems.add("run/questions.json cannot be read: " + firstLine(e.getMessage()));
        }
    }

    private JsonNode readTree(Path file, String label) {
        if (!Files.isRegularFile(file)) {
            problems.add(label + " is missing");
            return null;
        }
        try {
            return Json.readTree(file);
        } catch (RuntimeException e) {
            problems.add(label + " cannot be read: " + firstLine(e.getMessage()));
            return null;
        }
    }

    private String readText(Path file) {
        if (!Files.isRegularFile(file)) {
            return null;
        }
        try {
            return TextFiles.read(file);
        } catch (RuntimeException e) {
            problems.add(dir.relativize(file) + " cannot be read: " + firstLine(e.getMessage()));
            return null;
        }
    }

    private void readPermissions(Path file) {
        listRefusals = new ArrayList<>();
        if (!Files.isRegularFile(file)) {
            problems.add("permissions.jsonl is missing");
            return;
        }
        for (JsonNode line : lines(file)) {
            if (!"reject".equals(line.path("decision").asText())) {
                continue;
            }
            Refusal x = new Refusal(line.path("by").asText(""), line.path("kind").asText(""), text(line, "command"),
                    text(line, "path"), text(line, "reason"));
            if ("guard".equals(x.by())) {
                guardRefusals.add(x);
            } else {
                listRefusals.add(x);
            }
        }
    }

    /** The file guard's lines: {@code {"time","sessionId","tool","summary","decision"}}; a {@code deny} or {@code ask} is a refusal.
     *  The SDK route's runner does not log its tool gate's denials (the list of what the runner should add is in the notes). */
    private void readToolLog(Path file) {
        if (!Files.isRegularFile(file)) {
            return;
        }
        for (JsonNode line : lines(file)) {
            String decision = line.path("decision").asText("");
            if (!decision.equals("deny") && !decision.equals("ask")) {
                continue;
            }
            String tool = line.path("tool").asText("").toLowerCase(Locale.ROOT);
            String summary = text(line, "summary");
            String kind = switch (tool) {
                case "powershell", "bash", "shell", "sh" -> "shell";
                case "edit", "create", "write", "str_replace_editor", "apply_patch" -> "write";
                case "view", "read", "glob", "grep" -> "read";
                default -> tool;
            };
            guardRefusals.add(new Refusal("guard", kind, "shell".equals(kind) ? summary : null,
                    "shell".equals(kind) ? null : summary, tool + " " + decision));
        }
    }

    private List<JsonNode> lines(Path file) {
        List<JsonNode> out = new ArrayList<>();
        try {
            for (String l : Files.readAllLines(file)) {
                if (l.isBlank()) {
                    continue;
                }
                try {
                    out.add(Json.parse(l));
                } catch (RuntimeException e) {
                    problems.add(file.getFileName() + " holds a line that is not JSON");
                }
            }
        } catch (IOException e) {
            problems.add(file.getFileName() + " cannot be read: " + e.getMessage());
        }
        return out;
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }

    private static String firstLine(String s) {
        if (s == null) {
            return "";
        }
        int i = s.indexOf('\n');
        return i < 0 ? s : s.substring(0, i);
    }

    // ---- facts the shape checks use ----

    /** The agents of the state's {@code step.issued} events of kind {@code agent}, in order; null with no state. */
    List<String> agentsIssued() {
        if (state == null) {
            return null;
        }
        List<String> out = new ArrayList<>();
        for (JsonNode h : state.path("history")) {
            if ("step.issued".equals(h.path("event").asText()) && "agent".equals(h.path("detail").path("kind").asText())) {
                out.add(h.path("detail").path("agent").asText(""));
            }
        }
        return out;
    }

    /** How many grilling rounds the state records as completed; -1 with no state. */
    int roundsCompleted() {
        if (state == null) {
            return -1;
        }
        int n = 0;
        for (JsonNode h : state.path("history")) {
            if ("grill.round.completed".equals(h.path("event").asText())) {
                n++;
            }
        }
        return n;
    }

    /** The {@code reportedModel} of the state's {@code step.reported} events, in order; null with no state. */
    List<String> modelsReportedInState() {
        if (state == null) {
            return null;
        }
        List<String> out = new ArrayList<>();
        for (JsonNode h : state.path("history")) {
            if ("step.reported".equals(h.path("event").asText()) && h.path("detail").hasNonNull("reportedModel")) {
                out.add(h.path("detail").path("reportedModel").asText());
            }
        }
        return out;
    }

    List<String> questionProblems() {
        return questions == null ? null : QuestionRules.problems(questions);
    }

    /** The brief with the workspace path replaced and line ends and trailing blanks made equal; null with no brief. */
    String normalizedBrief() {
        if (brief == null) {
            return null;
        }
        String t = brief.replace("\r\n", "\n");
        if (workspace != null && !workspace.isBlank()) {
            String back = workspace;
            String fwd = workspace.replace('\\', '/');
            t = t.replace(back, "<workspace>").replace(fwd, "<workspace>");
            t = t.replace(back.replace("\\", "\\\\"), "<workspace>");
        }
        StringBuilder sb = new StringBuilder();
        for (String l : t.split("\n", -1)) {
            sb.append(l.stripTrailing()).append('\n');
        }
        return sb.toString().strip();
    }

    /** True when the allow list would have let this refused call through. */
    boolean wouldBeAllowed(Refusal r, AllowList list) {
        Path ws;
        try {
            ws = workspace == null || workspace.isBlank() ? Path.of(".") : Path.of(workspace);
        } catch (InvalidPathException e) {
            ws = Path.of(".");
        }
        PermissionAsk ask = new PermissionAsk("parity", null, null, r.kind(), null, r.command(), r.path(), null, null, null);
        return list.decide(ask, ws, List.of()).allowed();
    }
}
