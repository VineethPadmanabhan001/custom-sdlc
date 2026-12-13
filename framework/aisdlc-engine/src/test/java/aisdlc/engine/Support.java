package aisdlc.engine;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.assertj.core.api.AbstractThrowableAssert;

/** Small helpers shared by the engine's tests. */
public final class Support {

    private Support() {
    }

    /** Asserts that the call fails with an {@link AisdlcException} of the given exit code, and returns the assertion. */
    public static AbstractThrowableAssert<?, ? extends Throwable> assertExit(int code, org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        return assertThatThrownBy(call).isInstanceOfSatisfying(AisdlcException.class,
                e -> org.assertj.core.api.Assertions.assertThat(e.exitCode()).as(e.getMessage()).isEqualTo(code));
    }

    public static List<String> openFindingIds(TestEnv env) {
        List<String> ids = new ArrayList<>();
        JsonNode root = Json.readTree(env.root.resolve("docs/aisdlc").resolve(TestEnv.FEATURE).resolve("findings.json"));
        for (JsonNode f : root.path("findings")) {
            if ("open".equals(f.path("status").asText())) {
                ids.add(f.path("id").asText());
            }
        }
        return ids;
    }

    public static List<String> requirementIds(TestEnv env) throws IOException {
        TreeSet<String> ids = new TreeSet<>();
        Pattern fr = Pattern.compile("FR-\\d+");
        try (Stream<Path> s = Files.list(env.featureDir().resolve("design/chunks"))) {
            for (Path p : s.toList()) {
                Matcher m = fr.matcher(TextFiles.read(p));
                while (m.find()) {
                    ids.add(m.group());
                }
            }
        }
        return new ArrayList<>(ids);
    }

    /** The text of a clarifications.md that passes the check: every open finding named, every requirement listed. */
    public static String validClarifications(TestEnv env) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("# Clarifications: ").append(TestEnv.FEATURE).append("\n\n## Clarifications\n\n");
        sb.append("### C-001: Findings recorded\n- Findings: ").append(String.join(", ", openFindingIds(env))).append("\n");
        sb.append("- Decision: noted.\n\n## Corrections to the design\n\nNone.\n\n## Deviations from the contract\n\nNone.\n\n");
        sb.append("## Assumptions\n\nNone.\n\n## Deferred\n\nNone.\n\n## Requirements\n\n");
        for (String fr : requirementIds(env)) {
            sb.append("- ").append(fr).append(": requirement text.\n");
        }
        return sb.toString();
    }
}
