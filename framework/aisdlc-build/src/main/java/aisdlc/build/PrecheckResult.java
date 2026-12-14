package aisdlc.build;

import aisdlc.core.FeatureState;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * One precheck result: the file {@code .aisdlc/local/prechecks/<feature>/PC-nnnn.json} (spec section 6.4). Fields are
 * public and the key order is fixed. {@code warnings} and {@code failure.items} are additions to the spec's example.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonPropertyOrder({"id", "at", "feature", "branch", "head", "treeHash", "by", "counted", "work", "attempt", "step", "forced",
    "result", "failure", "maven", "tests", "contract", "pom", "warnings"})
public class PrecheckResult {

    public static final String GREEN = "green";
    public static final String RED = "red";
    public static final String INFRASTRUCTURE = "infrastructure";

    /** The step loop ran it after a reported agent attempt. */
    public static final String BY_STEP = "step";
    /** A person (or any caller other than the step loop) ran it. */
    public static final String BY_COMMAND = "command";
    /** A person ran it to fulfil a pending check (precheck.inStep false). */
    public static final String BY_PENDING_CHECK = "pending-check";

    public String id;
    public String at;
    public String feature;
    public String branch;
    public String head;
    public String treeHash;
    public String by;
    public boolean counted;
    public String work;
    public Integer attempt;
    public String step;
    public boolean forced;
    /** green | red | infrastructure */
    public String result;
    /** Null when green. */
    public Failure failure;
    public Maven maven = new Maven();
    public Tests tests = new Tests();
    public ContractSection contract = new ContractSection();
    public Pom pom = new Pom();
    public List<String> warnings = new ArrayList<>();

    /** True when the build is green and every report check passed or was accepted. */
    public boolean green() {
        return GREEN.equals(result);
    }

    public boolean red() {
        return RED.equals(result);
    }

    public boolean infrastructure() {
        return INFRASTRUCTURE.equals(result);
    }

    /** The failure kind, or null when green. */
    public String kind() {
        return failure == null ? null : failure.kind;
    }

    /**
     * True when the result is red only because of skipped tests, missing tests or test-configuration changes that are
     * not accepted yet (spec 8.5, item 5): the step loop then asks the developer ({@code ask} type {@code tests}).
     */
    public boolean redOnlyForAcceptance() {
        return red() && failure != null && ReportChecks.ACCEPTABLE_KINDS.contains(failure.kind);
    }

    /** The index entry for the state's {@code prechecks} list. */
    public FeatureState.PrecheckEntry toIndexEntry() {
        FeatureState.PrecheckEntry e = new FeatureState.PrecheckEntry();
        e.id = id;
        e.at = at;
        e.treeHash = treeHash;
        e.result = result;
        e.counted = counted;
        e.work = work;
        return e;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonPropertyOrder({"kind", "summary", "excerpt", "items"})
    public static class Failure {
        /**
         * compile | test | contract | skipped | missing | pom-repository | pom-tests | effective-contract | timeout |
         * dependency | jvm | wrapper | unknown
         */
        public String kind;
        public String summary;
        /** At most 80 relevant lines. */
        public String excerpt;
        /** For skipped, missing and pom-tests: the items that need accepting (test IDs or configuration-change keys). */
        public List<String> items = new ArrayList<>();

        public Failure() {
        }

        public Failure(String kind, String summary, String excerpt) {
            this.kind = kind;
            this.summary = summary;
            this.excerpt = excerpt;
        }
    }

    @JsonPropertyOrder({"command", "javaHome", "exitCode", "durationMs", "log"})
    public static class Maven {
        public List<String> command = new ArrayList<>();
        public String javaHome;
        public int exitCode;
        public long durationMs;
        /** Relative to the repo root; null when Maven did not run. */
        public String log;
    }

    @JsonPropertyOrder({"run", "failed", "errors", "skipped", "passed", "failedTests", "skippedTests", "missingTests"})
    public static class Tests {
        public int run;
        public int failed;
        public int errors;
        public int skipped;
        public List<String> passed = new ArrayList<>();
        public List<FailedTest> failedTests = new ArrayList<>();
        public List<String> skippedTests = new ArrayList<>();
        public List<String> missingTests = new ArrayList<>();
    }

    @JsonPropertyOrder({"id", "message"})
    public static class FailedTest {
        public String id;
        public String message;

        public FailedTest() {
        }

        public FailedTest(String id, String message) {
            this.id = id;
            this.message = message;
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonPropertyOrder({"mode", "file", "calls", "violations", "uncoveredOperations", "uncoveredResponses"})
    public static class ContractSection {
        /** on | report | off */
        public String mode = "off";
        public String file;
        public int calls;
        public List<Violation> violations = new ArrayList<>();
        public List<String> uncoveredOperations = new ArrayList<>();
        public List<String> uncoveredResponses = new ArrayList<>();
    }

    @JsonPropertyOrder({"operation", "status", "test", "message"})
    public static class Violation {
        public String operation;
        public int status;
        public String test;
        public String message;

        public Violation() {
        }

        public Violation(String operation, int status, String test, String message) {
            this.operation = operation;
            this.status = status;
            this.test = test;
            this.message = message;
        }
    }

    @JsonPropertyOrder({"addedRepositories", "testConfigChanges"})
    public static class Pom {
        public List<String> addedRepositories = new ArrayList<>();
        public List<String> testConfigChanges = new ArrayList<>();
    }
}
