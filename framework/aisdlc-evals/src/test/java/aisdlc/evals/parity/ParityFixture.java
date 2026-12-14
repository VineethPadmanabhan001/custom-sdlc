package aisdlc.evals.parity;

import aisdlc.core.Json;
import aisdlc.questions.Question;
import aisdlc.questions.QuestionsFile;
import aisdlc.questions.Round;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Graded runs of both routes as fixture folders (what Invoke-GrillEval.ps1 and sdk-run leave), made in a temp folder. */
final class ParityFixture {

    static final String MODEL = "claude-sonnet-5.5";
    static final String AGENT = "aisdlc:griller";

    /** One run; every field is a good run's, and a test changes one. */
    static final class Run {
        final String route;
        final String name;
        double recall = 0.9;
        int neither = 0;
        List<String> models = List.of(MODEL);
        int rounds = 1;
        boolean batch = true;
        boolean validQuestions = true;
        String agent = AGENT;
        List<String> reported = List.of(MODEL);
        String brief = "# Brief: grilling round 1 for sample\n\nThe workspace is <ws>.\n\n## Task\n\nGrill it.\n";
        String sessionModel = MODEL;
        String sessionAgent = AGENT;
        /** The usage line's {@code usageEvents}: 0 means the model never reported, and the line holds the configured model. */
        int usageEvents = 1;
        /** permissions.jsonl lines (sdk), as {by, kind, command, decision}. */
        final List<String[]> permissions = new ArrayList<>();
        /** tools.jsonl lines (either route): {tool, summary, decision}. */
        final List<String[]> tools = new ArrayList<>();
        boolean noState;
        boolean noBrief;

        Run(String route, String name) {
            this.route = route;
            this.name = name;
        }

        Run recall(double r, int n) {
            this.recall = r;
            this.neither = n;
            return this;
        }
    }

    private ParityFixture() {
    }

    static Run run(String route, String name) {
        return new Run(route, name);
    }

    /** Writes the run under {@code <root>/<name>} and returns its folder. */
    static Path write(Path root, Run r) {
        try {
            Path dir = root.resolve(r.name);
            Path snap = dir.resolve("run");
            Files.createDirectories(snap);
            String ws = "C:\\evals\\" + r.route + "-" + r.name + "\\eval-1";
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("recall", r.recall);
            summary.put("questionsMatchingNeither", r.neither);
            Map<String, Object> cost = new LinkedHashMap<>();
            cost.put("models", "cli".equals(r.route) ? r.models : List.of());
            Json.write(dir.resolve("report.json"), Map.of("schema", 1, "summary", summary, "cost", cost));

            QuestionsFile f = new QuestionsFile();
            for (int i = 1; i <= r.rounds; i++) {
                f.rounds.add(new Round(i, "2026-12-13T10:00:00Z", r.batch));
            }
            Question q = new Question();
            q.id = "GQ-001";
            q.round = 1;
            q.question = "Which name?";
            q.why = r.validQuestions ? "They differ." : "";
            q.recommended = "orderId";
            q.answerer = "developer";
            q.stakes = "medium";
            f.questions.add(q);
            Json.write(snap.resolve("questions.json"), f);

            if (!r.noState) {
                List<Object> history = new ArrayList<>();
                history.add(Map.of("at", "t", "event", "step.issued", "detail",
                        Map.of("kind", "agent", "agent", r.agent, "brief", ".aisdlc/local/briefs/0123456789abcdef.md")));
                if (!r.reported.isEmpty()) {
                    Map<String, Object> d = new LinkedHashMap<>();
                    d.put("reportedModel", r.reported.get(0));
                    history.add(Map.of("at", "t", "event", "step.reported", "detail", d));
                }
                for (int i = 0; i < r.rounds; i++) {
                    history.add(Map.of("at", "t", "event", "grill.round.completed", "detail", Map.of("round", i + 1)));
                }
                Json.write(snap.resolve("state.json"), Map.of("schema", 2, "history", history));
            }
            if (!r.noBrief) {
                Files.writeString(snap.resolve("brief.md"), r.brief.replace("<ws>", ws.replace("\\", "/")));
            }
            Files.writeString(snap.resolve("workspace.txt"), ws + "\n");

            if ("sdk".equals(r.route)) {
                List<Object> sessions = new ArrayList<>();
                sessions.add(Map.of("agent", r.sessionAgent, "model", r.sessionModel, "usageEvents", r.usageEvents));
                Json.write(dir.resolve("usage.json"), Map.of("schema", 1, "sessions", sessions));
                StringBuilder sb = new StringBuilder();
                for (String[] p : r.permissions) {
                    Map<String, Object> line = new LinkedHashMap<>();
                    line.put("by", p[0]);
                    line.put("kind", p[1]);
                    line.put("command", "shell".equals(p[1]) ? p[2] : null);
                    line.put("path", "shell".equals(p[1]) ? null : p[2]);
                    line.put("decision", p[3]);
                    line.put("reason", "because");
                    sb.append(Json.compact(line)).append("\n");
                }
                Files.writeString(dir.resolve("permissions.jsonl"), sb.toString());
            }
            if (!r.tools.isEmpty()) {
                StringBuilder sb = new StringBuilder();
                for (String[] t : r.tools) {
                    sb.append(Json.compact(Map.of("time", "t", "sessionId", "s", "tool", t[0], "summary", t[1], "decision", t[2])))
                            .append("\n");
                }
                Files.writeString(snap.resolve("tools.jsonl"), sb.toString());
            }
            return dir;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A route's folder of runs with these recalls (and no question matching neither). */
    static Path route(Path root, String route, double... recalls) {
        Path dir = root.resolve(route);
        for (int i = 0; i < recalls.length; i++) {
            write(dir, run(route, "run-" + (i + 1)).recall(recalls[i], 0));
        }
        return dir;
    }
}
