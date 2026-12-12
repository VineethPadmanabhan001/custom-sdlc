package aisdlc.plan;

import aisdlc.core.FeatureState;
import java.util.List;

/**
 * One entry of the plan's revision log: {@code ### REV-001: <date> <kind>} with {@code Reason}, {@code Asked by},
 * {@code Added}, {@code Changed} and {@code Superseded} lines. Written by the jar only ({@link PlanWriter}).
 */
public record RevisionEntry(String id, String date, String kind, String reason, String askedBy, List<String> added,
                            List<String> changed, List<String> superseded) {

    /** From the state's revision record. {@code date} is the day (the first 10 characters of {@code at} are used when null). */
    public static RevisionEntry from(FeatureState.Revision r, String date) {
        String day = date != null ? date : (r.at != null && r.at.length() >= 10 ? r.at.substring(0, 10) : "");
        String by = r.by == null || r.by.isBlank() ? "developer" : r.by;
        String ref = r.question != null && !r.question.isBlank() ? r.question : r.task;
        String asked = ref == null || ref.isBlank() ? by : by + " (" + ref + ")";
        return new RevisionEntry(r.id, day, r.kind, r.reason == null ? "" : r.reason, asked, r.added, r.changed, r.superseded);
    }

    /** The lines to append, without line endings: heading, a blank line, five bullets. */
    List<String> lines() {
        return List.of(
                "### " + id + ": " + date + " " + kind,
                "",
                "- Reason: " + oneLine(reason),
                "- Asked by: " + oneLine(askedBy),
                "- Added: " + list(added),
                "- Changed: " + list(changed),
                "- Superseded: " + list(superseded));
    }

    private static String list(List<String> v) {
        return v == null || v.isEmpty() ? "none" : String.join(", ", v);
    }

    private static String oneLine(String s) {
        return s == null || s.isBlank() ? "none" : s.replaceAll("\\s*\\R\\s*", " ").strip();
    }
}
