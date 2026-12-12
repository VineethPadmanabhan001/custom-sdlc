package aisdlc.build;

import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Reads and writes the result files of section 6.4 and hands out the next ID. */
public final class BuildStore {

    private static final Pattern PC = Pattern.compile("^PC-(\\d+)\\.json$");
    private static final Pattern T = Pattern.compile("^T-(\\d+)\\.json$");

    private final Paths paths;

    public BuildStore(Paths paths) {
        this.paths = paths;
    }

    /** {@code PC-0001} for the first; one more than the highest file. */
    public String nextPrecheckId(String feature) {
        return "PC-" + format(max(paths.prechecksDir(feature), PC) + 1);
    }

    /** {@code T-0001} for the first; one more than the highest file. */
    public String nextTestId(String feature) {
        return "T-" + format(max(paths.testsDir(feature), T) + 1);
    }

    public void write(PrecheckResult r) {
        Json.write(paths.precheckFile(r.feature, r.id), r);
    }

    public void write(String feature, TestRunResult r) {
        Json.write(paths.testRunFile(feature, r.id), r);
    }

    public Optional<PrecheckResult> precheck(String feature, String id) {
        Path f = paths.precheckFile(feature, id);
        return Files.isRegularFile(f) ? Optional.of(Json.read(f, PrecheckResult.class)) : Optional.empty();
    }

    public Optional<TestRunResult> testRun(String feature, String id) {
        Path f = paths.testRunFile(feature, id);
        return Files.isRegularFile(f) ? Optional.of(Json.read(f, TestRunResult.class)) : Optional.empty();
    }

    /** The newest {@code limit} precheck results of the feature, newest first. Unreadable files are skipped. */
    public List<PrecheckResult> recentPrechecks(String feature, int limit) {
        List<Integer> numbers = numbers(paths.prechecksDir(feature), PC);
        List<PrecheckResult> out = new ArrayList<>();
        for (int i = numbers.size() - 1; i >= 0 && out.size() < limit; i--) {
            Path f = paths.precheckFile(feature, "PC-" + format(numbers.get(i)));
            try {
                out.add(Json.read(f, PrecheckResult.class));
            } catch (AisdlcException e) {
                // a damaged file is ignored
            }
        }
        return out;
    }

    private static String format(int n) {
        return String.format("%04d", n);
    }

    private static int max(Path dir, Pattern pattern) {
        List<Integer> n = numbers(dir, pattern);
        return n.isEmpty() ? 0 : n.get(n.size() - 1);
    }

    /** The numbers of the matching files, ascending. */
    private static List<Integer> numbers(Path dir, Pattern pattern) {
        List<Integer> out = new ArrayList<>();
        if (!Files.isDirectory(dir)) {
            return out;
        }
        try (Stream<Path> s = Files.list(dir)) {
            s.forEach(p -> {
                Matcher m = pattern.matcher(p.getFileName().toString());
                if (m.matches()) {
                    out.add(Integer.parseInt(m.group(1)));
                }
            });
        } catch (IOException e) {
            // an unreadable folder has no results
        }
        out.sort(null);
        return out;
    }
}
