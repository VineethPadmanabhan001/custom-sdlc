package aisdlc.probe;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What one probe found. {@code evidence} is one short line of fixed phrases and numbers: no host names, user names or
 * company names (the runner redacts what it knows, but a probe never copies raw output into it). {@code settings} are
 * the platform settings the finding picks, by dotted key; the runner writes only those that are probe keys and that
 * the probe declared. {@code steps} are the lines a manual or ui probe prints.
 */
public record Outcome(Status status, String evidence, Map<String, String> settings, List<String> steps) {

    public Outcome {
        settings = settings == null ? Map.of() : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(settings));
        steps = steps == null ? List.of() : List.copyOf(steps);
    }

    public static Outcome pass(String evidence) {
        return new Outcome(Status.PASS, evidence, Map.of(), List.of());
    }

    public static Outcome pass(String evidence, Map<String, String> settings) {
        return new Outcome(Status.PASS, evidence, settings, List.of());
    }

    public static Outcome fail(String evidence) {
        return new Outcome(Status.FAIL, evidence, Map.of(), List.of());
    }

    /** A failed probe that still settles a setting (a fallback path is picked because the first path failed). */
    public static Outcome fail(String evidence, Map<String, String> settings) {
        return new Outcome(Status.FAIL, evidence, settings, List.of());
    }

    public static Outcome skipped(String evidence) {
        return new Outcome(Status.SKIPPED, evidence, Map.of(), List.of());
    }

    public static Outcome info(String evidence) {
        return new Outcome(Status.INFO, evidence, Map.of(), List.of());
    }

    public static Outcome info(String evidence, List<String> steps) {
        return new Outcome(Status.INFO, evidence, Map.of(), steps);
    }

    public static Outcome manual(String evidence, List<String> steps) {
        return new Outcome(Status.MANUAL, evidence, Map.of(), steps);
    }

    /** One setting. */
    public static Map<String, String> setting(String key, String value) {
        return Map.of(key, value);
    }
}
