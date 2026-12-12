package aisdlc.build;

import aisdlc.core.FeatureState;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The checks on a build that exited 0 (spec 9.4): skipped tests, missing tests and test-configuration changes turn a
 * green run red until the developer accepts them ({@code acceptedSkips}, O-24). An accepted item is matched by its key:
 * the test ID for a skipped or missing test, the configuration-change key (such as {@code pom.xml#surefire:skipTests=true})
 * for a POM change.
 */
public final class ReportChecks {

    /** Failure kinds that the developer can accept (the step loop's {@code ask} of type {@code tests}). */
    public static final Set<String> ACCEPTABLE_KINDS = Set.of("skipped", "missing", "pom-tests");

    private ReportChecks() {
    }

    /**
     * The failure for a build that exited 0 with no failing test, or null when everything is accepted. The kind is
     * the first of {@code skipped}, {@code missing}, {@code pom-tests} that has an unaccepted item.
     */
    public static PrecheckResult.Failure evaluate(List<String> skipped, List<String> missing, List<String> configChanges,
                                                  List<FeatureState.AcceptedSkip> accepted) {
        Set<String> ok = new HashSet<>();
        if (accepted != null) {
            for (FeatureState.AcceptedSkip a : accepted) {
                ok.add(a.test);
            }
        }
        List<String> s = skipped.stream().filter(x -> !ok.contains(x)).toList();
        List<String> m = missing.stream().filter(x -> !ok.contains(x)).toList();
        List<String> c = configChanges.stream().filter(x -> !ok.contains(x)).toList();
        if (s.isEmpty() && m.isEmpty() && c.isEmpty()) {
            return null;
        }
        String kind = !s.isEmpty() ? "skipped" : !m.isEmpty() ? "missing" : "pom-tests";
        List<String> parts = new ArrayList<>();
        if (!s.isEmpty()) {
            parts.add(s.size() + (s.size() == 1 ? " skipped test" : " skipped tests"));
        }
        if (!m.isEmpty()) {
            parts.add(m.size() + (m.size() == 1 ? " missing test" : " missing tests"));
        }
        if (!c.isEmpty()) {
            parts.add(c.size() + (c.size() == 1 ? " test-configuration change" : " test-configuration changes"));
        }
        List<String> items = new ArrayList<>();
        items.addAll(s);
        items.addAll(m);
        items.addAll(c);
        PrecheckResult.Failure f = new PrecheckResult.Failure(kind,
                "the build passed, but " + String.join(", ", parts) + " not accepted yet",
                excerpt(s, m, c));
        f.items = items;
        return f;
    }

    private static String excerpt(List<String> skipped, List<String> missing, List<String> config) {
        List<String> lines = new ArrayList<>();
        skipped.forEach(x -> lines.add("skipped: " + x));
        missing.forEach(x -> lines.add("missing: " + x));
        config.forEach(x -> lines.add("test configuration changed: " + x));
        return String.join("\n", lines.size() > 80 ? lines.subList(0, 80) : lines);
    }
}
