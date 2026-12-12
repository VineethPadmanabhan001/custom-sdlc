package aisdlc.build;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.util.ArrayList;
import java.util.List;

/** One {@code aisdlc test} run: the file {@code .aisdlc/local/tests/<feature>/T-nnnn.json} (spec section 6.4). Never counted. */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonPropertyOrder({"id", "at", "selector", "expectFail", "treeHash", "branch", "work", "step", "result", "failure", "tests", "log",
    "durationMs", "warning"})
public class TestRunResult {

    /** passed | failed | error | skipped */
    public static final String PASSED = "passed";
    public static final String FAILED = "failed";
    public static final String ERROR = "error";
    public static final String SKIPPED = "skipped";

    public String id;
    public String at;
    public String selector;
    public boolean expectFail;
    public String treeHash;
    public String branch;
    public String work;
    public String step;
    /** green | red | infrastructure */
    public String result;
    /** Null when green (an addition to the spec's example). */
    public PrecheckResult.Failure failure;
    public List<TestCase> tests = new ArrayList<>();
    public String log;
    public long durationMs;
    public String warning;

    public boolean green() {
        return PrecheckResult.GREEN.equals(result);
    }

    public boolean red() {
        return PrecheckResult.RED.equals(result);
    }

    public boolean infrastructure() {
        return PrecheckResult.INFRASTRUCTURE.equals(result);
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonPropertyOrder({"id", "status", "message"})
    public static class TestCase {
        public String id;
        public String status;
        public String message;

        public TestCase() {
        }

        public TestCase(String id, String status, String message) {
            this.id = id;
            this.status = status;
            this.message = message;
        }
    }
}
