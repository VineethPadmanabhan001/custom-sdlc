package aisdlc.evals.build;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** What the grader needs from {@code plan.md}: the phases and each task's box, kind and supersession. */
final class PlanView {

    /** One task. {@code superseded} is true when the task has a {@code Superseded by} line. */
    record Task(String id, int phase, String title, boolean ticked, String kind, boolean superseded, String finishedBy) {

        boolean contractSetup() {
            return "contract-setup".equals(kind);
        }
    }

    private static final Pattern PHASE = Pattern.compile("^###\\s+P(\\d+)\\s*:");
    private static final Pattern TASK = Pattern.compile("^-\\s+\\[([ xX])\\]\\s+(P(\\d+)-T\\d+)\\s*:\\s*(.*?)\\s*$");
    private static final Pattern KEY = Pattern.compile("^\\s+-\\s+([A-Za-z][A-Za-z ]*?)\\s*:\\s*(.*?)\\s*$");

    private final int phases;
    private final List<Task> tasks;

    private PlanView(int phases, List<Task> tasks) {
        this.phases = phases;
        this.tasks = tasks;
    }

    int phases() {
        return phases;
    }

    List<Task> tasks() {
        return tasks;
    }

    List<Task> tasksOfPhase(int phase) {
        List<Task> out = new ArrayList<>();
        for (Task t : tasks) {
            if (t.phase() == phase) {
                out.add(t);
            }
        }
        return out;
    }

    static PlanView parse(String markdown) {
        int phases = 0;
        List<Task> tasks = new ArrayList<>();
        String[] lines = markdown.replace("\r", "").split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            Matcher pm = PHASE.matcher(lines[i]);
            if (pm.find()) {
                phases = Math.max(phases, Integer.parseInt(pm.group(1)));
                continue;
            }
            Matcher tm = TASK.matcher(lines[i]);
            if (!tm.find()) {
                continue;
            }
            String kind = "code";
            boolean superseded = false;
            String finishedBy = "";
            for (int j = i + 1; j < lines.length; j++) {
                Matcher km = KEY.matcher(lines[j]);
                if (!km.find()) {
                    break;
                }
                String key = km.group(1).toLowerCase();
                String value = km.group(2);
                if (key.equals("kind") && !value.isBlank()) {
                    kind = value.toLowerCase();
                } else if (key.equals("superseded by") && !value.isBlank() && !value.equalsIgnoreCase("none")) {
                    superseded = true;
                } else if (key.equals("finished by")) {
                    finishedBy = value;
                }
            }
            tasks.add(new Task(tm.group(2), Integer.parseInt(tm.group(3)), tm.group(4), !tm.group(1).equals(" "), kind,
                    superseded, finishedBy));
        }
        return new PlanView(phases, tasks);
    }
}
