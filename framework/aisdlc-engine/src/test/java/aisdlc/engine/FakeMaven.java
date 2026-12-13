package aisdlc.engine;

import aisdlc.core.ProcessRunner;
import aisdlc.core.TextFiles;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The fake Maven of the engine's end-to-end test ({@link EndToEndSlice1bTest}), for any test that runs the real
 * precheck ({@link PrecheckCheckRunner}, {@code HumanActions.precheckForce}) on {@link SampleStory}'s service without
 * Maven. Each run writes Maven's log, a Surefire report with the four tests the sample plan names, and, once the
 * contract-test setup is in the service, the contract calls. {@link #redNext} makes the next runs fail to compile.
 * Lines of the log go to the request's listener, when it has one. It never reports a process (no marker pid).
 *
 * <pre>
 * FakeMaven maven = new FakeMaven(env.root);
 * StepRegistry registry = StepRegistry.standard(env.engine).withCheckRunner(new PrecheckCheckRunner(env.engine, maven));
 * StepEngine steps = new StepEngine(env.engine, registry);
 * </pre>
 */
public final class FakeMaven implements ProcessRunner {

    /** The log of a green run. */
    public static final String LOG_GREEN = "[INFO] --- compiler:3.14.0:compile (default-compile) @ orders ---\n"
            + "[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0\n[INFO] BUILD SUCCESS\n";
    /** The log of a run that does not compile. */
    public static final String LOG_COMPILE = "[INFO] --- maven-compiler-plugin:3.14.0:compile (default-compile) @ orders ---\n"
            + "[ERROR] COMPILATION ERROR :\n[ERROR] /x/src/main/java/com/example/search/OrderSearch.java:[3,9] cannot find symbol\n"
            + "[INFO] BUILD FAILURE\n";

    private final Path root;
    private int runs;
    private int redNext;

    /** @param repoRoot the repo whose {@code target/} the fake writes */
    public FakeMaven(Path repoRoot) {
        this.root = repoRoot;
    }

    /** The next {@code n} runs fail to compile (exit 1); the ones after are green again. */
    public FakeMaven redNext(int n) {
        this.redNext = n;
        return this;
    }

    /** How many times Maven ran. */
    public int runs() {
        return runs;
    }

    @Override
    public Result run(Request req) {
        runs++;
        if (redNext > 0) {
            redNext--;
            return finish(req, 1, LOG_COMPILE);
        }
        StringBuilder x = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<testsuite name=\"all\" tests=\"4\">\n");
        for (String[] c : new String[][] {{"com.example.status.OrderStatusContractTest", "knownOrder"},
            {"com.example.status.OrderStatusContractTest", "unknownOrder"}, {"com.example.status.StatusDerivationTest",
                "shippedAndDelivered"}, {"com.example.search.SearchTest", "byCustomer"}}) {
            x.append("  <testcase name=\"").append(c[1]).append("\" classname=\"").append(c[0]).append("\" time=\"0.01\"/>\n");
        }
        x.append("</testsuite>\n");
        TextFiles.write(root.resolve("target/surefire-reports/TEST-com.example.AllTests.xml"), x.toString());
        if (Files.exists(root.resolve("src/test/resources/aisdlc-contract.properties"))) {
            TextFiles.write(root.resolve("target/aisdlc/contract-calls.jsonl"),
                    "{\"method\":\"GET\",\"path\":\"/v1/orders/A-1001/status\",\"status\":200,\"valid\":true,\"violations\":[],"
                    + "\"test\":\"com.example.status.OrderStatusContractTest#knownOrder\"}\n"
                    + "{\"method\":\"GET\",\"path\":\"/v1/orders/Z-9/status\",\"status\":404,\"valid\":true,\"violations\":[],"
                    + "\"test\":\"com.example.status.OrderStatusContractTest#unknownOrder\"}\n");
        }
        return finish(req, 0, LOG_GREEN);
    }

    private static Result finish(Request req, int exit, String log) {
        if (req.logFile() != null) {
            TextFiles.write(req.logFile(), log);
        }
        if (req.listener() != null) {
            for (String line : log.split("\n")) {
                req.listener().line(line);
            }
        }
        return Result.of(exit, log);
    }
}
