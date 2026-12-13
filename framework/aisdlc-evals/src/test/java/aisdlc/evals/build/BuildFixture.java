package aisdlc.evals.build;

import aisdlc.core.Json;
import aisdlc.core.ProcessRunner;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A finished build-e2e workspace, made in a temp folder with real git (local repos only, no network): a bare origin, the
 * plan branch and the phase branches with their commits, and the files the jar leaves under {@code .aisdlc/local}.
 * {@link Flaws} break one thing at a time.
 */
final class BuildFixture {

    static final String FEATURE = "order-status";
    static final String PREFIX = "aisdlc/" + FEATURE + "/";
    static final Path KEY = Path.of("..", "evals", "build", "expect.yaml");

    /** What to get wrong. All false is a good run. */
    record Flaws(boolean missingPr, boolean redPrecheck, boolean missingPatch, boolean badTrailer, boolean unpushed,
                 boolean untickedTask, boolean setupHasTrailer, boolean prWithoutDeviations, boolean prWithoutMarker,
                 boolean lastPrListsOnlyPatched, boolean noContractCalls, boolean violations, boolean notComplete,
                 boolean stoppedWork, boolean reportedModel) {

        static Flaws none() {
            return new Flaws(false, false, false, false, false, false, false, false, false, false, false, false, false, false, false);
        }
    }

    /** Small copy-and-change helper for {@link Flaws}. */
    static final class Builder {
        boolean missingPr, redPrecheck, missingPatch, badTrailer, unpushed, untickedTask, setupHasTrailer, prWithoutDeviations,
                prWithoutMarker, lastPrListsOnlyPatched, noContractCalls, violations, notComplete, stoppedWork, reportedModel;

        Builder(Flaws f) {
            missingPr = f.missingPr();
            redPrecheck = f.redPrecheck();
            missingPatch = f.missingPatch();
            badTrailer = f.badTrailer();
            unpushed = f.unpushed();
            untickedTask = f.untickedTask();
            setupHasTrailer = f.setupHasTrailer();
            prWithoutDeviations = f.prWithoutDeviations();
            prWithoutMarker = f.prWithoutMarker();
            lastPrListsOnlyPatched = f.lastPrListsOnlyPatched();
            noContractCalls = f.noContractCalls();
            violations = f.violations();
            notComplete = f.notComplete();
            stoppedWork = f.stoppedWork();
            reportedModel = f.reportedModel();
        }

        Flaws build() {
            return new Flaws(missingPr, redPrecheck, missingPatch, badTrailer, unpushed, untickedTask, setupHasTrailer,
                    prWithoutDeviations, prWithoutMarker, lastPrListsOnlyPatched, noContractCalls, violations, notComplete,
                    stoppedWork, reportedModel);
        }
    }

    static Flaws flaw(java.util.function.Consumer<Builder> c) {
        Builder b = new Builder(Flaws.none());
        c.accept(b);
        return b.build();
    }

    final Path root;
    final Path workspace;
    final Path origin;
    final Path out;
    final Flaws flaws;
    private final ProcessRunner runner = ProcessRunner.system();

    private BuildFixture(Path root, Flaws flaws) {
        this.root = root;
        this.workspace = root.resolve("ws");
        this.origin = root.resolve("origin.git");
        this.out = root.resolve("out");
        this.flaws = flaws;
    }

    /**
     * Builds the workspace with two phases. The git part (the slow part) is made once for each combination of the flaws that
     * change commits, and copied; the files under {@code .aisdlc/local} are written for each call.
     */
    static BuildFixture build(Path root, Flaws flaws) throws IOException {
        Path base = base(flaws);
        copyTree(base, root);
        BuildFixture f = new BuildFixture(root, flaws);
        f.writeLocalFiles();
        return f;
    }

    private static final Map<String, Path> BASES = new java.util.HashMap<>();

    private static synchronized Path base(Flaws f) throws IOException {
        String key = "" + f.missingPatch() + f.badTrailer() + f.unpushed() + f.untickedTask() + f.setupHasTrailer() + f.reportedModel();
        Path existing = BASES.get(key);
        if (existing != null) {
            return existing;
        }
        Path dir = Files.createTempDirectory("aisdlc-build-fixture");
        BuildFixture b = new BuildFixture(dir, f);
        b.make();
        BASES.put(key, dir);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try (java.util.stream.Stream<Path> s = Files.walk(dir)) {
                s.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                    p.toFile().setWritable(true);
                    p.toFile().delete();
                });
            } catch (IOException e) {
                // best effort: it is a temp folder
            }
        }));
        return dir;
    }

    private static void copyTree(Path from, Path to) throws IOException {
        try (java.util.stream.Stream<Path> s = Files.walk(from)) {
            for (Path p : (Iterable<Path>) s::iterator) {
                Path target = to.resolve(from.relativize(p).toString());
                if (Files.isDirectory(p)) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(p, target);
                }
            }
        }
    }

    // ---- git ----

    String git(Path dir, String... args) {
        List<String> cmd = new ArrayList<>(List.of("git", "-C", dir.toString()));
        cmd.addAll(List.of(args));
        ProcessRunner.Result r = runner.run(ProcessRunner.Request.of(cmd, dir, Duration.ofMinutes(1)));
        if (!r.ok()) {
            throw new IllegalStateException("git " + String.join(" ", args) + " failed: " + r.out() + r.startError());
        }
        return r.out().strip();
    }

    private void commit(String message) throws IOException {
        Path msg = root.resolve("msg.txt");
        Files.writeString(msg, message);
        git(workspace, "add", "-A", "--", ".");
        git(workspace, "commit", "-q", "--allow-empty", "-F", msg.toString());
    }

    private void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    // ---- content ----

    static String trailers(String agent, String task) {
        return trailers(agent, task, false);
    }

    /** {@code reported}: the model line of a commit the UI made (O-86). */
    static String trailers(String agent, String task, boolean reported) {
        return "\n\nAI-Assisted: yes\nAI-Tool: GitHub Copilot\nAI-Agent: " + agent + "\nAI-Model-"
                + (reported ? "Reported" : "Configured") + ": claude-sonnet-5.5\n"
                + "AI-Task: " + task + "\nAI-Framework: aisdlc 0.1.0";
    }

    private static String plan(boolean p1t1, boolean p1t2, boolean p2t1) {
        return "# Plan: order-status\n\n## Approach\n\n- Chosen: A, because it is small.\n\n## Phases\n\n"
                + "### P1: Contract tests and the order lookup\n\n"
                + "- [" + (p1t1 ? "x" : " ") + "] P1-T1: Generate the contract-test setup\n"
                + "  - Kind: contract-setup\n  - Files: pom.xml, src/test/**\n  - Requirements: none\n  - Relies on: none\n  - Tests: none\n"
                + "- [" + (p1t2 ? "x" : " ") + "] P1-T2: Status of a known order\n"
                + "  - Files: src/main/java/**\n  - Requirements: FR-01\n  - Relies on: D-001\n  - Operations: getOrderStatus\n"
                + "  - Tests: OrderStatusContractTest\n" + (p1t2 ? "  - Finished by: aisdlc:builder\n" : "")
                + "\n### P2: Shipment and payment\n\n"
                + "- [" + (p2t1 ? "x" : " ") + "] P2-T1: Shipment and payment details\n"
                + "  - Files: src/main/java/**\n  - Requirements: FR-04, FR-05\n  - Relies on: D-003, D-004\n  - Operations: getOrderStatus\n"
                + "  - Tests: ShipmentTest\n" + (p2t1 ? "  - Finished by: aisdlc:builder-opus\n" : "")
                + "\n## Deviations\n\nNone.\n\n## Risks\n\n- None.\n\n## Deferred and waived\n\nNone.\n\n## Revision log\n\nNone.\n";
    }

    private static final String PATCHES_BOTH = "patches:\n  - deviation: D-001\n    locations:\n      - /components/schemas/OrderStatus/required\n"
            + "    ops:\n      - { op: replace, path: /components/schemas/OrderStatus/required/0, value: orderId }\n"
            + "  - deviation: D-005\n    locations:\n      - /components/schemas/OrderStatus/required\n"
            + "    ops:\n      - { op: add, path: /components/schemas/OrderStatus/required/-, value: customerReference }\n";

    private static final String PATCHES_C1_ONLY = "patches:\n  - deviation: D-001\n    locations:\n      - /components/schemas/OrderStatus/required\n"
            + "    ops:\n      - { op: replace, path: /components/schemas/OrderStatus/required/0, value: orderId }\n";

    private static String deviationsYaml(boolean withC5) {
        String s = "schema: 1\ncontract: orders-api\ndeviations:\n  order-status/D-001:\n    feature: order-status\n    clarification: D-001\n"
                + "    owner: \"API designers\"\n    side: design\n    status: active\n";
        if (withC5) {
            s += "\n  order-status/D-005:\n    feature: order-status\n    clarification: D-005\n    owner: \"API designers\"\n"
                    + "    side: design\n    status: active\n";
        }
        return s;
    }

    private static String effective(boolean withC5) {
        return "# Generated by aisdlc contract effective. Do not edit.\nopenapi: 3.0.3\ninfo:\n  title: Order Status API\n  version: 1.2.0\n"
                + "paths:\n  /v1/orders/{orderId}/status:\n    get:\n      operationId: getOrderStatus\n"
                + "components:\n  schemas:\n    OrderStatus:\n      type: object\n      required: [orderId, status, createdAt"
                + (withC5 ? ", customerReference" : "") + "]\n      properties:\n        orderId:\n          type: string\n"
                + "        customerReference:\n          type: string\n        status:\n          type: string\n"
                + "          enum: [NEW, PROCESSING, SHIPPED, DELIVERED, CANCELLED]\n"
                + "    Shipment:\n      type: object\n      properties:\n        trackingNumber:\n          type: string\n"
                + "        carrierCode:\n          type: string\n"
                + "    Payment:\n      type: object\n      properties:\n        amount:\n          type: number\n          format: double\n";
    }

    private static final String[][] DEVIATION_ROWS = {
        {"D-001", "Field orderId", "API designers", "design", "active"},
        {"D-002", "Status NEW", "API designers", "contract", "clarified"},
        {"D-003", "shipment.carrierCode", "BA", "contract", "clarified"},
        {"D-004", "payment.amount", "API designers", "assumption", "assumed"},
        {"D-005", "customerReference required", "API designers", "design", "active"}};

    private String prFile(String title, boolean allFive) {
        StringBuilder sb = new StringBuilder(title).append("\n\n## What this PR covers\n\nTasks.\n\n## AI assistance\n\n");
        sb.append(flaws.prWithoutMarker() ? "AI-Assisted: no\n" : "AI-Assisted: yes\n");
        sb.append("\n- P1-T2 finished by aisdlc:builder\n\n## Assumptions relied on\n\nNone.\n\n## Contract deviations\n\n");
        if (flaws.prWithoutDeviations()) {
            sb.append("None.\n");
        } else {
            sb.append("| Deviation | Title | Owner | Side | Status |\n|---|---|---|---|---|\n");
            for (String[] r : DEVIATION_ROWS) {
                boolean patched = r[0].equals("D-001") || r[0].equals("D-005");
                if (allFive || patched) {
                    sb.append("| order-status/").append(r[0]).append(" | ").append(r[1]).append(" | ").append(r[2]).append(" | ")
                            .append(r[3]).append(" | ").append(r[4]).append(" |\n");
                }
            }
        }
        sb.append("\n## Contract tests\n\non\n\n## Stack\n\nTarget the branch below.\n");
        return sb.toString();
    }

    // ---- the workspace ----

    private void make() throws IOException {
        Files.createDirectories(root);
        git(root, "init", "--bare", "-q", origin.toString());
        git(origin, "symbolic-ref", "HEAD", "refs/heads/main");
        Files.createDirectories(workspace);
        git(workspace, "init", "-q");
        git(workspace, "symbolic-ref", "HEAD", "refs/heads/main");
        git(workspace, "config", "user.name", "eval");
        git(workspace, "config", "user.email", "eval@invalid");
        git(workspace, "config", "core.autocrlf", "false");
        write(workspace.resolve("README.md"), "service\n");
        write(workspace.resolve("pom.xml"), "<project/>\n");
        commit("Service skeleton");
        git(workspace, "remote", "add", "origin", origin.toString());
        git(workspace, "push", "-q", "origin", "main");

        // the plan branch: documents written by the planner, then the audit report
        git(workspace, "switch", "-q", "-c", PREFIX + "plan");
        Path feature = workspace.resolve("docs/aisdlc/" + FEATURE);
        write(feature.resolve("plan.md"), plan(false, false, false));
        write(feature.resolve("clarifications.md"), "# Clarifications: order-status\n");
        write(feature.resolve("deviation-patches.yaml"), flaws.missingPatch() ? PATCHES_C1_ONLY : PATCHES_BOTH);
        write(workspace.resolve("docs/aisdlc/contract/orders-api.yaml"), "openapi: 3.0.3\n");
        write(workspace.resolve("docs/aisdlc/contract/deviations.yaml"), deviationsYaml(!flaws.missingPatch()));
        write(workspace.resolve("docs/aisdlc/contract/orders-api.effective.yaml"), effective(!flaws.missingPatch()));
        commit("order-status: documents" + "\n\nAI-Assisted: yes\nAI-Tool: GitHub Copilot\nAI-Agent: aisdlc:planner\nAI-Task: docs");
        write(feature.resolve("reports/plan.md"), "# Audit report: order-status (plan)\n\nHeader.\n");
        commit("order-status: audit report plan");
        git(workspace, "push", "-q", "-u", "origin", PREFIX + "plan");

        // phase 1
        git(workspace, "switch", "-q", "-c", PREFIX + "p1");
        write(workspace.resolve("src/test/java/contract/ContractTestBase.java"), "class ContractTestBase {}\n");
        write(feature.resolve("plan.md"), plan(true, false, false));
        commit("P1-T1: contract-test setup (generated)" + (flaws.setupHasTrailer() ? trailers("aisdlc:builder", "P1-T1", flaws.reportedModel()) : ""));
        write(workspace.resolve("src/main/java/Status.java"), "class Status {}\n");
        write(feature.resolve("plan.md"), flaws.untickedTask() ? plan(true, false, false) : plan(true, true, false));
        String t2 = trailers("aisdlc:builder", "P1-T2", flaws.reportedModel());
        if (flaws.badTrailer()) {
            t2 = t2.replace("AI-Tool: GitHub Copilot\n", "");
        }
        commit("P1-T2: Status of a known order" + t2);
        write(feature.resolve("reviews/p1.json"), "{\"schema\":1,\"phase\":\"P1\",\"rounds\":[{\"n\":1}],\"findings\":"
                + "[{\"id\":\"RF-001\",\"severity\":\"non-blocking\",\"status\":\"open\"}]}\n");
        write(feature.resolve("reports/p1.md"), "# Audit report: order-status (p1)\n\nHeader.\n");
        commit("order-status: audit report p1");
        git(workspace, "push", "-q", "-u", "origin", PREFIX + "p1");

        // phase 2
        git(workspace, "switch", "-q", "-c", PREFIX + "p2");
        write(workspace.resolve("src/main/java/Shipment.java"), "class Shipment {}\n");
        write(feature.resolve("plan.md"), plan(true, !flaws.untickedTask(), true));
        commit("P2-T1: Shipment and payment details" + trailers("aisdlc:builder-opus", "P2-T1", flaws.reportedModel()));
        write(feature.resolve("reports/p2.md"), "# Audit report: order-status (p2)\n\nHeader.\n");
        commit("order-status: audit report p2");
        if (!flaws.unpushed()) {
            git(workspace, "push", "-q", "-u", "origin", PREFIX + "p2");
        }
    }

    private void writeLocalFiles() throws IOException {
        Path local = workspace.resolve(".aisdlc/local");
        String head = git(workspace, "rev-parse", PREFIX + "p2");

        // state
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("schema", 2);
        state.put("feature", FEATURE);
        state.put("stage", flaws.notComplete() ? 11 : 12);
        if (!flaws.notComplete()) {
            state.put("completedAt", "2026-12-13T12:00:00Z");
        }
        List<Object> prs = new ArrayList<>();
        String[] shorts = {"plan", "p1", "p2"};
        String[] targets = {"main", PREFIX + "plan", PREFIX + "p1"};
        for (int i = 0; i < 3; i++) {
            if (flaws.missingPr() && i == 2) {
                continue;
            }
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("kind", i == 0 ? "plan" : "phase");
            p.put("branch", PREFIX + shorts[i]);
            p.put("target", targets[i]);
            p.put("file", ".aisdlc/local/pr-" + FEATURE + "-" + shorts[i] + ".md");
            p.put("number", 101 + i);
            prs.add(p);
        }
        state.put("prs", prs);
        Map<String, Object> work = new LinkedHashMap<>();
        work.put("P1-T1", workEntry("contract-setup", "done", List.of()));
        work.put("P1-T2", workEntry("task", flaws.stoppedWork() ? "stopped" : "done", List.of(attempt("aisdlc:builder", "green", true))));
        work.put("P2-T1", workEntry("task", "done", List.of(attempt("aisdlc:builder", "red", true), attempt("aisdlc:builder", "red", true),
                attempt("aisdlc:builder-opus", "green", true))));
        state.put("work", work);
        state.put("phases", List.of(Map.of("id", "P1", "review", Map.of("rounds", 1)), Map.of("id", "P2", "review", Map.of("rounds", 2))));
        state.put("acceptedSkips", List.of());
        Json.write(local.resolve(FEATURE + ".json"), state);

        // PR files
        for (int i = 0; i < 3; i++) {
            if (flaws.missingPr() && i == 2) {
                continue;
            }
            boolean allFive = i == 2 && !flaws.lastPrListsOnlyPatched();
            write(local.resolve("pr-" + FEATURE + "-" + shorts[i] + ".md"), prFile("order-status: " + shorts[i], allFive));
        }

        // the final forced precheck
        Map<String, Object> pc = new LinkedHashMap<>();
        pc.put("id", "PC-0009");
        pc.put("feature", FEATURE);
        pc.put("branch", PREFIX + "p2");
        pc.put("head", head);
        pc.put("by", "command");
        pc.put("counted", false);
        pc.put("forced", true);
        pc.put("result", flaws.redPrecheck() ? "red" : "green");
        if (flaws.redPrecheck()) {
            pc.put("failure", Map.of("kind", "test", "summary", "1 test failed"));
        }
        Map<String, Object> contract = new LinkedHashMap<>();
        contract.put("mode", "on");
        contract.put("file", "docs/aisdlc/contract/orders-api.effective.yaml");
        contract.put("calls", flaws.noContractCalls() ? 0 : 14);
        contract.put("violations", flaws.violations() ? List.of(Map.of("message", "createdAt is missing")) : List.of());
        contract.put("uncoveredOperations", List.of());
        contract.put("uncoveredResponses", List.of("GET /v1/orders/{orderId}/status 401"));
        pc.put("contract", contract);
        Json.write(local.resolve("prechecks/" + FEATURE + "/PC-0009.json"), pc);
        // an older, unforced one that must not be picked
        Map<String, Object> older = new LinkedHashMap<>(pc);
        older.put("id", "PC-0001");
        older.put("forced", false);
        older.put("result", "red");
        Json.write(local.resolve("prechecks/" + FEATURE + "/PC-0001.json"), older);

        // the run log and the usage files
        Files.createDirectories(out);
        List<Object> runs = new ArrayList<>();
        String[] names = {"plan", "build-p1", "review-p1", "build-p2", "review-p2"};
        for (String n : names) {
            Path usage = out.resolve("usage-" + n + ".json");
            Json.write(usage, Map.of("premiumRequests", 1, "models", List.of("claude-sonnet-5.5")));
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("name", n);
            r.put("skill", n.split("-")[0]);
            r.put("exitCode", 0);
            r.put("timedOut", false);
            r.put("seconds", 60);
            r.put("outcome", "ok");
            r.put("usageFile", usage.getFileName().toString());
            runs.add(r);
        }
        Map<String, Object> log = new LinkedHashMap<>();
        log.put("schema", 1);
        log.put("runs", runs);
        log.put("halted", null);
        Json.write(out.resolve("runs.json"), log);
    }

    private static Map<String, Object> workEntry(String kind, String status, List<Object> attempts) {
        Map<String, Object> w = new LinkedHashMap<>();
        w.put("kind", kind);
        w.put("status", status);
        w.put("attempts", attempts);
        return w;
    }

    private static Map<String, Object> attempt(String agent, String result, boolean counted) {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("agent", agent);
        a.put("result", result);
        a.put("counted", counted);
        return a;
    }
}
