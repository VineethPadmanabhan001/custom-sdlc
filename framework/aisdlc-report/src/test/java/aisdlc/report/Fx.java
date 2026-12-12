package aisdlc.report;

import aisdlc.contract.DeviationsFile;
import aisdlc.contract.EffectiveContract;
import aisdlc.core.Clock;
import aisdlc.core.Config;
import aisdlc.core.FeatureState;
import aisdlc.core.Ids;
import aisdlc.core.Json;
import aisdlc.core.Locations;
import aisdlc.core.Paths;
import aisdlc.core.ProcessRunner;
import aisdlc.core.StateStore;
import aisdlc.core.TextFiles;
import aisdlc.questions.NewQuestion;
import aisdlc.questions.QuestionService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A repo folder with a started feature (full mode, contract tests on) and every file the reports read: plan, clarifications,
 * questions, deviations with a pinned and an effective contract, prechecks, review findings. Built from fixed text and a
 * manual clock; git is only called where a test asks for it.
 */
final class Fx {

    static final String FEATURE = "order-status";
    static final String PLAN_BRANCH = "aisdlc/order-status/plan";
    static final String P1 = "aisdlc/order-status/p1";
    static final String P2 = "aisdlc/order-status/p2";
    static final Path PLATFORM = Path.of("..", "platform").toAbsolutePath().normalize();

    static final String CLARIFICATIONS = """
            # Clarifications: order-status

            ## Clarifications

            ### C-001: Status wording
            - Questions: GQ-001
            - Decision: Delivered wins over shipped.

            ## Corrections to the design

            None.

            ## Deviations from the contract

            ### D-001: Field orderId
            - Owner: API designers
            - Side: design
            - Build: Build orderId.

            ## Assumptions

            ### A-001: Cancelled orders
            - Question: GQ-001
            - Stakes: low
            - Assumed: Cancelled orders have no status.
            - Answerer: ba

            ### A-002: Page size
            - Question: GQ-002
            - Stakes: high
            - Assumed: The list returns 50 orders per page.
            - Answerer: api-designer

            ## Deferred

            None.

            ## Requirements

            - FR-01: Look up an order. Changed by: C-001.
            - FR-02: Derive its status. Changed by: D-001.
            - FR-03: Answer for an unknown order. Changed by: none.
            - FR-08: Load testing. Changed by: none.
            """;

    static final String PLAN = """
            # Plan: order-status

            ## Approach

            - Option A: One service class.
            - Option B: A status strategy per state.
            - Chosen: A, because the states are few.

            ## Phases

            ### P1: Contract tests and the order lookup

            - [x] P1-T1: Generate the contract-test setup
              - Kind: contract-setup
              - Files: pom.xml, src/test/**
              - Requirements: none
              - Relies on: none
              - Tests: none
              - Finished by: aisdlc:builder
            - [x] P1-T2: Status of a known order
              - Files: src/main/java/**/status/**, src/test/java/**/status/**
              - Requirements: FR-01, FR-02
              - Relies on: C-001, D-001, A-001
              - Operations: getOrderStatus
              - Tests: OrderStatusContractTest, StatusDerivationTest#shippedAndDelivered
              - Finished by: aisdlc:builder-opus

            ### P2: The rest of the API

            Goal: Everything else.

            - [ ] P2-T1: Unknown orders and the list
              - Files: src/main/java/**/orders/**
              - Requirements: FR-03
              - Relies on: A-002
              - Operations: GET /orders
              - Tests: OrderListContractTest
              - Revision: REV-001

            ## Deviations

            | Deviation | Side | Handling | Tasks |
            |---|---|---|---|
            | D-001 | design | Build orderId; contract tests validate against the effective contract | P1-T2 |

            ## Risks

            - The effective contract may change after a late answer.

            ## Deferred and waived

            | Item | Status | Reason | Agreed by |
            |---|---|---|---|
            | FR-08 | waived | Load testing is outside this build | developer |

            ## Revision log

            ### REV-001: 2026-12-11 comments

            - Reason: Review comments on the plan PR
            - Asked by: developer
            - Added: P2-T1
            - Changed: none
            - Superseded: none
            """;

    static final String CONTRACT = """
            openapi: 3.0.3
            info: { title: Orders, version: 1.0.0 }
            paths:
              /orders:
                get:
                  responses: { '200': { description: ok } }
              /orders/{id}/status:
                get:
                  operationId: getOrderStatus
                  responses: { '200': { description: ok } }
                parameters:
                  - { name: id, in: path, required: true, schema: { type: string } }
            """;

    final Path root;
    final Path teamDir;
    final Clock.Manual clock = Clock.manual(Instant.parse("2026-12-13T12:00:00Z"));
    final Locations locations;
    final StateStore store;
    final Paths paths;
    /** Commands run through the runner, in order. */
    final List<List<String>> commands = new ArrayList<>();
    String teamKitHead = "7f3a9c1d5e8b";
    ProcessRunner runner;

    Fx(Path tmp) throws Exception {
        this.root = tmp.resolve("repo");
        this.teamDir = tmp.resolve("team");
        Files.createDirectories(root);
        Files.createDirectories(teamDir);
        this.locations = Locations.of(PLATFORM, teamDir);
        this.store = new StateStore(root, clock);
        this.paths = new Paths(root);
        this.runner = request -> {
            commands.add(request.command());
            if (teamDir.equals(request.workDir().toAbsolutePath().normalize())) {
                return ProcessRunner.Result.of(0, teamKitHead + "\n");
            }
            return ProcessRunner.system().run(request);
        };
    }

    ReportEnv env() {
        return new ReportEnv(root, locations, clock, runner, "0.1.0-SNAPSHOT");
    }

    /** An environment whose platform home sets {@code contract.tests} (a platform-only key) and has the report templates. */
    ReportEnv envWithContractTests(Path tmp, String mode) throws Exception {
        Path home = tmp.resolve("platform-" + mode);
        Files.createDirectories(home.resolve("templates"));
        for (String t : List.of("audit-report.md", "pr-description.md")) {
            Files.copy(PLATFORM.resolve("templates").resolve(t), home.resolve("templates").resolve(t));
        }
        TextFiles.write(home.resolve("platform.yaml"), "contract:\n  tests: \"" + mode + "\"\n");
        return new ReportEnv(root, Locations.of(home, teamDir), clock, runner, "0.1.0-SNAPSHOT");
    }

    // ---- building ----

    static Fx full(Path tmp) throws Exception {
        Fx f = new Fx(tmp);
        f.state();
        f.documents();
        f.questions();
        f.contract();
        f.prechecks();
        f.review();
        return f;
    }

    FeatureState state() {
        FeatureState s = FeatureState.create(FEATURE, "full", Clock.fixed(Instant.parse("2026-12-10T08:00:00Z")));
        s.stage = 10;
        s.phase = 1;
        s.branches.put("plan", PLAN_BRANCH);
        s.phases.add(phase("P1", "Contract tests and the order lookup", P1, PLAN_BRANCH));
        s.phases.get(0).review.rounds = 2;
        s.phases.add(phase("P2", "The rest of the API", P2, P1));
        s.skipped.add(new FeatureState.Skip(1, "the design was already reviewed", "2026-12-10T08:01:00Z"));
        s.overrides.add(new FeatureState.Override(6, "plan", "phase size accepted", "2026-12-10T09:00:00Z"));
        FeatureState.AcceptedSkip a = new FeatureState.AcceptedSkip();
        a.test = "OrderListContractTest#paging";
        a.reason = "needs the paging service";
        a.at = "2026-12-10T15:00:00Z";
        a.step = "S-7";
        s.acceptedSkips.add(a);

        s.work.put("P1-T1", work("contract-setup", "P1", "done", "aisdlc:builder", "1111111111aaaa",
                attempt(1, "aisdlc:builder", "claude-sonnet-5.5", "green", true, "PC-0001", "setup generated")));
        s.work.put("P1-T2", work("task", "P1", "done", "aisdlc:builder-opus", "2222222222bbbb",
                attempt(1, "aisdlc:builder", "claude-sonnet-5.5", "red", true, "PC-0002", "one test failed"),
                attempt(2, "aisdlc:builder", "claude-sonnet-5.5", "red", true, "PC-0003", "same failure"),
                attempt(3, "aisdlc:builder-opus", "claude-opus-4.5", "green", true, "PC-0004", "fixed the mapping")));
        s.work.put("P1-review", work("review-fix", "P1", "done", "aisdlc:builder", "3333333333cccc",
                attempt(1, "aisdlc:builder", "claude-sonnet-5.5", "green", true, "PC-0005", "review fixes")));
        s.work.put("P1-fix-1", work("phase-fix", "P1", "done", "aisdlc:builder", "4444444444dddd",
                attempt(1, "aisdlc:builder", "claude-sonnet-5.5", "green", true, "PC-0006", "comments applied")));
        s.work.put("P2-T1", work("task", "P2", "by-hand", null, null));
        s.work.put("P2-T2", work("task", "P2", "partial", "partial", null));

        FeatureState.Revision r1 = new FeatureState.Revision();
        r1.id = "REV-001";
        r1.kind = "comments";
        r1.by = "developer";
        r1.reason = "Review comments on the plan PR";
        r1.at = "2026-12-11T09:30:00Z";
        r1.added = new ArrayList<>(List.of("P2-T1"));
        FeatureState.Revision r2 = new FeatureState.Revision();
        r2.id = "REV-002";
        r2.kind = "late-answer";
        r2.by = "jar";
        r2.reason = "Answer to GQ-002 differs from the assumption";
        r2.question = "GQ-002";
        r2.task = "P1-T2";
        r2.at = "2026-12-12T09:30:00Z";
        r2.changed = new ArrayList<>(List.of("P1-T2"));
        s.plan.revisions.add(r1);
        s.plan.revisions.add(r2);
        FeatureState.ContractRef c = new FeatureState.ContractRef();
        c.name = "orders-api";
        FeatureState.RedUntil red = new FeatureState.RedUntil();
        red.task = "P2-T1";
        red.since = "2026-12-12T09:31:00Z";
        red.reason = "late answer GQ-002";
        c.redUntil = red;
        s.contract = c;

        s.prs.add(pr("plan", null, PLAN_BRANCH, "main", 101, "2026-12-10T09:00:00Z", "2026-12-10T09:10:00Z",
                "2026-12-10T11:10:00Z"));
        FeatureState.Pr p1 = pr("phase", "P1", P1, PLAN_BRANCH, 102, "2026-12-10T14:00:00Z", "2026-12-10T14:05:00Z",
                "2026-12-11T10:00:00Z");
        FeatureState.Retarget rt = new FeatureState.Retarget();
        rt.target = "main";
        rt.preparedAt = "2026-12-11T09:00:00Z";
        rt.recordedAt = "2026-12-11T09:15:00Z";
        p1.retargets.add(rt);
        p1.outcome = "minor";
        s.prs.add(p1);

        history(s);
        s.completedAt = "2026-12-12T08:00:00Z";
        store.create(s);
        return s;
    }

    private static void history(FeatureState s) {
        agent(s, "G-1", "aisdlc:griller", 4, null, "2026-12-10T08:00:00Z", "2026-12-10T08:10:00Z");
        agent(s, "S-1", "aisdlc:planner", 6, null, "2026-12-10T08:10:00Z", "2026-12-10T08:40:00Z");
        agent(s, "S-2", "aisdlc:builder", 8, "P1-T2", "2026-12-10T12:00:00Z", "2026-12-10T12:20:00Z");
        agent(s, "S-3", "aisdlc:builder", 8, "P1-T2", "2026-12-10T12:30:00Z", "2026-12-10T12:45:00Z");
        agent(s, "S-3b", "aisdlc:builder", 8, "P1-T2", "2026-12-10T12:50:00Z", null);
        agent(s, "S-4", "aisdlc:reviewer", 9, "P1-review", "2026-12-10T13:00:00Z", "2026-12-10T13:10:00Z");
        agent(s, "S-5", "aisdlc:builder", 8, "P1-fix-1", "2026-12-11T15:00:00Z", "2026-12-11T15:30:00Z");
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("id", "R-1");
        d.put("why", "stop");
        s.history.add(new FeatureState.HistoryEntry("2026-12-10T13:30:00Z", "run.ended", d));
        Map<String, Object> d2 = new LinkedHashMap<>();
        d2.put("id", "R-2");
        d2.put("why", "done");
        s.history.add(new FeatureState.HistoryEntry("2026-12-10T13:40:00Z", "run.ended", d2));
    }

    private static void agent(FeatureState s, String id, String agent, int stage, String work, String issued, String reported) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("id", id);
        d.put("kind", "agent");
        d.put("stage", stage);
        d.put("agent", agent);
        if (work != null) {
            d.put("work", work);
        }
        s.history.add(new FeatureState.HistoryEntry(issued, "step.issued", d));
        if (reported != null) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("id", id);
            r.put("kind", "agent");
            s.history.add(new FeatureState.HistoryEntry(reported, "step.reported", r));
        }
    }

    static FeatureState.Phase phase(String id, String title, String branch, String base) {
        FeatureState.Phase p = new FeatureState.Phase();
        p.id = id;
        p.title = title;
        p.branch = branch;
        p.base = base;
        p.baseCommit = "0000000000";
        p.createdAt = "2026-12-10T10:00:00Z";
        return p;
    }

    static FeatureState.Work work(String kind, String phase, String status, String finishedBy, String commit,
                                  FeatureState.Attempt... attempts) {
        FeatureState.Work w = new FeatureState.Work();
        w.kind = kind;
        w.phase = phase;
        w.status = status;
        w.finishedBy = finishedBy;
        w.commit = commit;
        w.attempts.addAll(List.of(attempts));
        return w;
    }

    static FeatureState.Attempt attempt(int n, String agent, String model, String result, boolean counted, String precheck,
                                        String summary) {
        FeatureState.Attempt a = new FeatureState.Attempt();
        a.n = n;
        a.agent = agent;
        a.model = model;
        a.result = result;
        a.counted = counted;
        a.precheck = precheck;
        a.summary = summary;
        return a;
    }

    static FeatureState.Pr pr(String kind, String phase, String branch, String target, int number, String prepared,
                              String recorded, String mergedAt) {
        FeatureState.Pr p = new FeatureState.Pr();
        p.kind = kind;
        p.phase = phase;
        p.branch = branch;
        p.target = target;
        p.number = number;
        p.preparedAt = prepared;
        p.recordedAt = recorded;
        p.headCommit = null;
        if (mergedAt != null) {
            p.merged = new FeatureState.Merged();
            p.merged.at = mergedAt;
            p.merged.by = "message";
        }
        return p;
    }

    void documents() {
        TextFiles.write(paths.planMd(FEATURE), PLAN);
        TextFiles.write(paths.clarificationsMd(FEATURE), CLARIFICATIONS);
        TextFiles.write(paths.findingsJson(FEATURE),
                "{\"schema\":1,\"findings\":[{\"id\":\"F-001\",\"status\":\"open\"},{\"id\":\"F-002\",\"status\":\"resolved\"}]}\n");
        TextFiles.write(paths.docsLog(), "{\"feature\":\"order-status\",\"url\":\"a\"}\n{\"feature\":\"order-status\"}\n"
                + "{\"feature\":\"other\"}\nnot json\n{\"feature\":\"order-status\"}\n");
    }

    void questions() {
        QuestionService q = new QuestionService(root, FEATURE, clock, aisdlc.core.Templates.of(root));
        q.add(List.of(
                new NewQuestion("Do cancelled orders have a status?", "FR-01", "No status", "ba", true, "low", List.of(),
                        List.of()),
                new NewQuestion("How many orders per page?", "FR-03", "50", "api-designer", false, "high", List.of(),
                        List.of()),
                new NewQuestion("Which wording wins?", "FR-02", "Delivered", "developer", false, "medium", List.of(),
                        List.of())));
        q.acceptRecommended("GQ-001");
        q.acceptRecommended("GQ-002");
        q.answer("GQ-002", "100 per page", "different");
    }

    /** A pinned contract, one deviation, and the effective contract written from them. */
    void contract() {
        Path pinned = paths.contractFile("orders-api");
        TextFiles.write(pinned, CONTRACT);
        ObjectNode pin = Json.mapper().createObjectNode();
        ObjectNode source = pin.putObject("source");
        source.put("kind", "local");
        source.put("path", "orders-api.yaml");
        pin.put("file", "orders-api.yaml");
        pin.put("sha256", Ids.sha256(pinned));
        pin.put("pinnedAt", "2026-12-10T08:30:00Z");
        Json.write(paths.pinFile(), pin);
        DeviationsFile f = new DeviationsFile();
        f.contract = "orders-api";
        DeviationsFile.Entry e = new DeviationsFile.Entry();
        e.feature = FEATURE;
        e.clarification = "D-001";
        e.title = "Field orderId; the contract has id";
        e.owner = "API designers";
        e.side = "design";
        e.answer = "developer, in chat";
        e.question = "GQ-003";
        e.findings = new ArrayList<>(List.of("F-001"));
        e.locations = new ArrayList<>(List.of("/paths/~1orders~1{id}~1status/get/operationId"));
        e.ops = new ArrayList<>(List.of(Json.parse(
                "{\"op\":\"replace\",\"path\":\"/paths/~1orders~1{id}~1status/get/operationId\",\"value\":\"getStatusByOrderId\"}")));
        f.deviations.put(DeviationsFile.key(FEATURE, "D-001"), e);
        f.write(paths.deviationsFile());
        new EffectiveContract(root, clock, Config.load(root, locations)).write(FEATURE);
    }

    void prechecks() {
        precheck("PC-0001", "red", P1, List.of(), List.of(), 0);
        precheck("PC-0002", "green", P1, List.of("com.acme.OrderStatusContractTest#knownOrder",
                "com.acme.OrderStatusContractTest#unknownOrder", "com.acme.StatusDerivationTest#shippedAndDelivered"),
                List.of(), 12);
        precheck("PC-0003", "green", P2, List.of("com.acme.OrderListContractTest#list"), List.of(), 3);
        precheck("PC-0004", "red", P1, List.of(), List.of("com.acme.StatusDerivationTest#shippedAndDelivered"), 0);
    }

    private void precheck(String id, String result, String branch, List<String> passed, List<String> failed, int calls) {
        ObjectNode n = Json.mapper().createObjectNode();
        n.put("id", id);
        n.put("at", "2026-12-10T12:00:00Z");
        n.put("feature", FEATURE);
        n.put("branch", branch);
        n.put("result", result);
        ObjectNode tests = n.putObject("tests");
        var passedArr = tests.putArray("passed");
        passed.forEach(passedArr::add);
        var failedArr = tests.putArray("failedTests");
        failed.forEach(x -> failedArr.addObject().put("id", x).put("message", "expected delivered"));
        tests.putArray("skippedTests");
        tests.putArray("missingTests");
        ObjectNode c = n.putObject("contract");
        c.put("mode", "on");
        c.put("calls", calls);
        c.putArray("violations");
        c.putArray("uncoveredOperations").add("GET /orders");
        c.putArray("uncoveredResponses").add("GET /orders/{id}/status 404");
        Json.write(paths.precheckFile(FEATURE, id), n);
    }

    void review() {
        String json = """
                { "schema": 1, "phase": "P1",
                  "rounds": [ { "n": 1, "agent": "aisdlc:reviewer" }, { "n": 2, "agent": "aisdlc:reviewer" } ],
                  "findings": [
                    { "id": "RF-001", "round": 1, "severity": "blocking", "title": "Unknown order returns 200", "task": "P1-T2",
                      "status": "resolved",
                      "history": [ { "round": 2, "status": "resolved", "by": "jar", "note": "test now green" } ] },
                    { "id": "RF-002", "round": 2, "severity": "non-blocking", "title": "Name the mapper", "task": "P1-T2",
                      "status": "open", "history": [] } ] }
                """;
        TextFiles.write(paths.reviewFindingsJson(FEATURE, 1), json);
    }

    JsonNode readState() {
        return Json.readTree(paths.stateFile(FEATURE));
    }
}
