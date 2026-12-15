package aisdlc.ui.web.stages;

import aisdlc.core.FeatureState;
import java.util.List;

/**
 * The fixed words of each stage, in one place so the wording is reviewed once (UI redesign plan, step 2;
 * ui-redesign.md section 2). The numbers are the engine's ({@code Stages}): 0 is start, 12 the retro. The engine's code
 * names, the routes and the CLI do not change; only what a person reads does.
 */
public final class StageTexts {

    public static final String UNDERSTAND = "Understand";
    public static final String PLAN = "Plan";
    public static final String BUILD = "Build, once per phase";
    public static final String CLOSE = "Close";

    /**
     * One stage's words.
     *
     * @param stage the engine's number
     * @param name  the display name
     * @param group the group the stage list shows it under, or null for stage 0
     */
    public record Text(int stage, String name, String group) {
    }

    private static final List<Text> TEXTS = List.of(
            new Text(0, "Start", null),
            new Text(1, "Gather inputs", UNDERSTAND),
            new Text(2, "Pin the API contract", UNDERSTAND),
            new Text(3, "Check design against contract", UNDERSTAND),
            new Text(4, "Questions", UNDERSTAND),
            new Text(5, "Clarifications record", UNDERSTAND),
            new Text(6, "Plan", PLAN),
            new Text(7, "Plan pull request", PLAN),
            new Text(8, "Build", BUILD),
            new Text(9, "Code review", BUILD),
            new Text(10, "Phase pull request", BUILD),
            new Text(11, "Finish and report", CLOSE),
            new Text(12, "Retro", CLOSE));

    private StageTexts() {
    }

    /** The stage's words; a number outside 0 to 12 gets "Stage n" and no group. */
    public static Text of(int stage) {
        return stage >= 0 && stage < TEXTS.size() ? TEXTS.get(stage) : new Text(stage, "Stage " + stage, null);
    }

    /** The display name: "Questions" for stage 4. */
    public static String name(int stage) {
        return of(stage).name();
    }

    /** The workflow's name as the start form says it: "Full workflow", "Understand only", "Quick change". */
    public static String modeName(String mode) {
        if (FeatureState.MODE_FULL.equals(mode)) {
            return "Full workflow";
        }
        if (FeatureState.MODE_UNDERSTAND.equals(mode)) {
            return "Understand only";
        }
        if (FeatureState.MODE_QUICK.equals(mode)) {
            return "Quick change";
        }
        return mode == null ? "" : mode;
    }
}
