package aisdlc.ui.web.trail;

import aisdlc.ui.web.approvals.ScreenPermissionBroker;
import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import aisdlc.questions.Answer;
import aisdlc.questions.Question;
import aisdlc.runner.ApprovalLog;
import aisdlc.runner.PermissionPolicy;
import aisdlc.runner.UsageLine;
import aisdlc.ui.web.trail.Trail.Entry;
import aisdlc.ui.web.trail.Trail.Kind;
import aisdlc.ui.web.trail.Trail.Who;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** What happened, in sentences: from the history, the usage lines, the answers and the comments (UI redesign, step 4). */
class TrailTest {

    private static final String BASE = "/r/0123456789ab/f/order-status";

    private final FeatureState s = new FeatureState();
    private final List<UsageLine> usage = new ArrayList<>();
    private final List<Question> questions = new ArrayList<>();
    private final List<Trail.Comment> comments = new ArrayList<>();
    private final List<ApprovalLog.Line> approvals = new ArrayList<>();
    private int minute;

    TrailTest() {
        s.feature = "order-status";
        s.phases = new ArrayList<>();
    }

    private void event(String event, Object... kv) {
        Map<String, Object> d = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            d.put((String) kv[i], kv[i + 1]);
        }
        s.history.add(new FeatureState.HistoryEntry(at(++minute), event, kv.length == 0 ? null : d));
    }

    private static String at(int minute) {
        return "2026-12-14T10:%02d:00Z".formatted(minute);
    }

    private List<Entry> all() {
        return Trail.of(BASE, s, usage, questions, comments, approvals);
    }

    private Entry last() {
        List<Entry> all = all();
        return all.get(all.size() - 1);
    }

    @Test
    void theConflictAndLibraryEventsSayWhatWasAskedAnsweredAndStarted() {
        // review X2
        event("conflict.asked", "id", "CQ-1", "phase", "P2", "question", "Keep both fields?", "recommended", "Both");
        assertThat(last().text()).contains("CQ-1").contains("Keep both fields?");
        event("conflict.answered", "id", "CQ-1", "choice", "own", "phase", "P2", "question", "Keep both fields?", "answer",
                "Keep P1's only");
        assertThat(last().text()).contains("Keep P1's only");
        event("conflict.committed", "phase", "P2", "commit", "abcdef1234567", "empty", false, "agents",
                List.of("aisdlc:resolver (sonnet)"));
        assertThat(last().text()).contains("aisdlc:resolver (sonnet)");
        event("conflict.paused", "phase", "plan", "onto", "main", "files", List.of("docs/aisdlc/x/plan.md"), "branch", "b");
        assertThat(last().text()).contains("the plan branch").doesNotContain("phase plan");
        event("library.started", "repo", "api-servicing", "path", "D:\\repos\\api-servicing", "feature", "order-status",
                "libraryFeature", "order-status", "cloned", true, "how", "started");
        assertThat(last().text()).contains("Started the linked feature order-status in api-servicing, which it cloned");
        event("library.noted", "note", "DN-001", "libraries", List.of("api-servicing"), "configured", false);
        assertThat(last().text()).contains("api-servicing").contains("inferred").doesNotContain("Recorded \"");
    }

    private void use(String step, String model, long millis, String outcome) {
        usage.add(new UsageLine(at(30), "order-status", 8, step, null, "aisdlc:builder", "sdk-1", model, 0, 0, 0, 0, 0, 0, null,
                1, millis, "ui", outcome));
    }

    @Test
    void anEntryNamesItsStageAndPhaseFromWhereTheWorkflowWas() {
        FeatureState.Phase p1 = new FeatureState.Phase();
        p1.id = "P1";
        FeatureState.Phase p2 = new FeatureState.Phase();
        p2.id = "P2";
        s.phases.addAll(List.of(p1, p2));
        event("start", "mode", "full", "branch", "aisdlc/order-status/plan");
        event("state.advance", "from", 0);
        event("ingest", "source", "design.docx", "chunks", 13, "sha256", "c8715e3aa", "changed", 0, "removed", 0);
        for (int i = 1; i <= 9; i++) {
            event("state.advance", "from", i);
        }
        event("branch.pushed", "branch", "aisdlc/order-status/p1", "commit", "abcdef012");
        event("state.advance", "from", 10);
        event("phase.branch", "phase", "P2", "branch", "aisdlc/order-status/p2", "base", "aisdlc/order-status/p1");
        List<Entry> all = all();
        assertThat(all.get(0).where()).isEqualTo("Start");
        assertThat(all.get(2).where()).isEqualTo("1 Gather inputs");
        assertThat(all.get(2).text()).isEqualTo("Added the design document.");
        assertThat(all.get(2).proof()).isEqualTo("design.docx, 13 sections, fingerprint c8715e3");
        assertThat(all).extracting(Entry::text).contains("Pushed the branch.");
        assertThat(all.stream().filter(e -> e.text().startsWith("Pushed")).findFirst().orElseThrow().where())
                .isEqualTo("10 Phase pull request, phase 1");
        assertThat(last().where()).isEqualTo("8 Build, phase 2");
    }

    @Test
    void anAgentRunIsOneEntryWithItsModelItsTimeItsBriefAndItsSteps() {
        event("step.issued", "id", "S-1", "kind", "agent", "agent", "aisdlc:griller", "stage", 4, "brief",
                ".aisdlc/local/briefs/0123456789abcdef.md");
        event("step.reported", "id", "S-1");
        event("grill.run.completed", "questionsAdded", 6, "track", "technical");
        use("S-1", "claude-sonnet-5.5", 60_000, "idle");
        use("S-1", null, 42_000, "idle");
        Entry e = all().get(0);
        assertThat(e.who()).isEqualTo(Who.AGENT);
        assertThat(e.kind()).isEqualTo(Kind.AGENT_RUN);
        assertThat(e.text()).isEqualTo("Griller run 1: asked 6 questions (technical).");
        assertThat(e.proof()).as("the turns of one step are added up").isEqualTo("claude-sonnet-5.5, 1 min 42 s");
        assertThat(e.links()).extracting(Trail.Link::href).containsExactly(BASE + "/briefs/0123456789abcdef", BASE + "/runs/S-1");
    }

    @Test
    void aRunSaysHowItEnded() {
        event("step.issued", "id", "S-1", "kind", "agent", "agent", "aisdlc:builder", "stage", 8, "work", "P1-T1");
        event("step.expired", "id", "S-1");
        event("step.issued", "id", "S-2", "kind", "agent", "agent", "aisdlc:builder", "stage", 8, "work", "P1-T1");
        s.openStep = new FeatureState.OpenStep();
        s.openStep.id = "S-2";
        use("S-2", "claude-sonnet-5.5", 134_000, "error");
        List<String> texts = all().stream().map(Entry::text).toList();
        assertThat(texts).contains("Builder run 1, on P1-T1: given up before it was done.",
                "Builder run 2, on P1-T1: not finished yet.");
        assertThat(last().proof()).isEqualTo("claude-sonnet-5.5, 2 min 14 s, ended with error");
    }

    @Test
    void theGreenCheckStandsBeforeTheTickThatRestsOnIt() {
        FeatureState.Work w = new FeatureState.Work();
        w.commit = "abf31b5000";
        FeatureState.Attempt a = new FeatureState.Attempt();
        a.n = 1;
        a.step = "S-1";
        a.result = "green";
        a.precheck = "PC-0003";
        w.attempts.add(a);
        s.work.put("P1-T3", w);
        event("step.issued", "id", "S-1", "kind", "agent", "agent", "aisdlc:builder", "stage", 8, "work", "P1-T3");
        event("step.reported", "id", "S-1");
        event("task.done", "task", "P1-T3", "commit", "abf31b5000");
        event("attempt.green", "work", "P1-T3", "attempt", 1);
        // both at the same second, as the engine writes them
        s.history.get(3).at = s.history.get(2).at;
        assertThat(all()).extracting(Entry::text).containsExactly("Builder run 1, on P1-T3: wrote a test and the code.",
                "Ran the full check PC-0003: green.", "Ticked P1-T3 and made its commit.");
        assertThat(all().get(0).links()).extracting(Trail.Link::href).contains(BASE + "/attempts/P1-T3/1",
                BASE + "/checks/PC-0003");
        assertThat(all().get(1).links()).extracting(Trail.Link::href).containsExactly(BASE + "/checks/PC-0003");
    }

    @Test
    void anAcceptedChangeStandsBeforeTheContractItWentInto() {
        event("contract.patches", "merged", List.of("order-status/D-005"));
        event("patch.accepted", "deviation", "D-005");
        assertThat(all()).extracting(Entry::text).containsExactly(
                "Accepted the change to the contract's working copy for D-005.",
                "Wrote the accepted changes into the contract's working copy: D-005.");
    }

    @Test
    void onlyTheLastGreenAttemptIsTheCommit() {
        FeatureState.Work w = new FeatureState.Work();
        w.commit = "c2";
        for (int i = 1; i <= 3; i++) {
            FeatureState.Attempt a = new FeatureState.Attempt();
            a.n = i;
            a.result = i == 2 ? "red" : "green";
            a.ref = i == 2 ? "refs/aisdlc/attempts/order-status/P1-review/2" : null;
            w.attempts.add(a);
        }
        assertThat(Trail.saved(w, w.attempts.get(0))).as("a later commit holds it").isNull();
        assertThat(Trail.saved(w, w.attempts.get(1))).isEqualTo("refs/aisdlc/attempts/order-status/P1-review/2");
        assertThat(Trail.saved(w, w.attempts.get(2))).isEqualTo("c2");
    }

    @Test
    void anOverrideAndAWaiverCarryTheReason() {
        FeatureState.Override o = new FeatureState.Override(4, "exit check of stage 4 (grill): 1 blocking question is open",
                "the BA is away", at(2));
        s.overrides.add(o);
        event("state.advance", "from", 3);
        event("state.advance", "from", 4, "overridden", true);
        Entry e = last();
        assertThat(e.mark()).isEqualTo("Override");
        assertThat(e.kind()).isEqualTo(Kind.DECISION);
        assertThat(e.text()).isEqualTo("Went on from Questions past a failed check: 1 blocking question is open.");
        assertThat(e.proof()).isEqualTo("Your reason: the BA is away");
        event("knowledge.waived", "id", "resilience.timeouts", "rule", "M2", "task", "P1-T2", "reason", "no client here");
        assertThat(last().text()).isEqualTo("Waived rule M2 of resilience.timeouts for P1-T2.");
        assertThat(last().mark()).isEqualTo("Waiver");
    }

    @Test
    void answersOfOnePersonInARowAreOneEntry() {
        for (String id : List.of("GQ-001", "GQ-002")) {
            answer(id, "developer", Answer.UI, at(5));
        }
        answer("GQ-003", "Priya N.", Answer.IMPORT, at(6));
        List<Entry> all = all();
        assertThat(all).extracting(Entry::text).containsExactly("Answered GQ-001, GQ-002.", "Answered GQ-003.");
        assertThat(all.get(0).actor()).isEqualTo("You");
        assertThat(all.get(1).actor()).isEqualTo("Priya N.");
        assertThat(all.get(1).proof()).isEqualTo("Recorded by you, from an imported file");
        assertThat(all.get(0).without(BASE + "/stages/4").links()).as("no link to the page it stands on").isEmpty();
        assertThat(all.get(0).without(BASE + "/stages/5").links()).hasSize(1);
    }

    @Test
    void housekeepingBetweenTwoAnswersDoesNotPartThem() {
        event("run.started", "frontEnd", "ui");
        event("run.ended", "why", "asked");
        answer("GQ-001", "developer", Answer.UI, at(1));
        answer("GQ-002", "developer", Answer.UI, at(3));
        assertThat(all()).extracting(Entry::text).containsExactly("Opened a run from the UI.", "Closed the run (asked).",
                "Answered GQ-001, GQ-002.");
    }

    private void answer(String id, String by, String source, String at) {
        Question q = new Question();
        q.id = id;
        q.answer = new Answer();
        q.answer.by = by;
        q.answer.source = source;
        q.answer.at = at;
        questions.add(q);
    }

    @Test
    void aCommentBelongsToItsDocumentsStage() {
        comments.add(new Trail.Comment("plan.md", at(1), "P1-T2", "Split this one."));
        assertThat(all().get(0).stage()).isEqualTo(6);
        assertThat(all().get(0).text()).isEqualTo("Commented on P1-T2.");
        assertThat(all().get(0).proof()).isEqualTo("\"Split this one.\"");
    }

    @Test
    void anEventWithoutASentenceIsNeverDropped() {
        event("something.new", "x", 1);
        assertThat(last().text()).isEqualTo("Recorded \"something.new\".");
        assertThat(last().minor()).isTrue();
        // a line without a detail must not break the page
        event("attempt.failed");
        event("state.advance");
        event("review.round");
        assertThat(all()).hasSizeGreaterThanOrEqualTo(4);
    }

    @Test
    void aReasonThatSaysNothingIsLeftOutAndAPathIsTheReposOwn() {
        approvals.add(new ApprovalLog.Line(at(2), at(1), "r1", 4, "S-1", null, "aisdlc:griller", "read", "docs\\x.md",
                "Read file: docs\\x.md", "ALLOWED_ONCE", null));
        approvals.add(new ApprovalLog.Line(at(3), at(1), "r2", 4, "S-1", null, "aisdlc:griller", "shell", "aisdlc test",
                "Running command", "ALLOWED_ONCE", null));
        assertThat(all()).extracting(Entry::proof).containsExactly("docs\\x.md", "aisdlc test");
        assertThat(Trails.inRepo("Read file: D:\\ws\\docs\\x.md", "D:\\ws")).isEqualTo("Read file: docs\\x.md");
        assertThat(Trails.inRepo("D:\\ws", "D:\\ws")).isEqualTo("the repo");
        assertThat(Trails.inRepo("D:/ws/docs/x.md and C:\\other", "D:\\ws")).isEqualTo("docs/x.md and C:\\other");
    }

    @Test
    void aContractPinnedEarlyStillBelongsToItsOwnStage() {
        event("ingest", "source", "design.docx");
        event("state.advance", "from", 0);
        event("contract.pin", "name", "orders-api", "sha256", "3ffd02b930");
        assertThat(all().get(0).stage()).as("before the first move").isEqualTo(1);
        assertThat(last().stage()).isEqualTo(2);
    }

    @Test
    void aLateAnswerSaysWhatCameOfIt() {
        event("lateanswers.handled", "questions", List.of("GQ-025"));
        event("lateanswers.processed", "questions", List.of("GQ-025"), "how", "as-assumed");
        assertThat(all().stream().filter(e -> !e.minor())).extracting(Entry::text)
                .containsExactly("The late answer to GQ-025 is what was assumed. Nothing had to change.");
    }

    private void request(String id, String decision, String note) {
        approvals.add(new ApprovalLog.Line(at(20), at(19), id, 8, "S-1", "P1-T2", "aisdlc:builder", "shell", "aisdlc test",
                "Run the tests", decision, note));
    }

    @Test
    void eachRequestOfAnAgentSaysWhoDecidedAndWhy() {
        request("r1", "WAITING", null);
        request("r2", "ALLOWED_ONCE", null);
        request("r3", "ALLOWED_FOR_RUN", "all `aisdlc test` calls");
        request("r4", "DENIED", "use the fast test");
        request("r5", "DENIED", PermissionPolicy.TURN_ENDED);
        request("r6", "REFUSED_BY_GUARD", PermissionPolicy.REFUSED + "git push is for people");
        request("r7", "ALLOWED_BY_CHOICE", PermissionPolicy.BY_CHOICE);
        request("r8", "NOT_AVAILABLE", null);
        request("r9", "ALLOWED_BY_RULE", PermissionPolicy.BY_RULE);
        s.openStep = new FeatureState.OpenStep();
        s.openStep.id = "S-1";
        List<Entry> all = all();
        assertThat(all).allSatisfy(e -> assertThat(e.kind()).isEqualTo(Kind.APPROVAL))
                .allSatisfy(e -> assertThat(e.phase()).isEqualTo("P1"));
        assertThat(all).extracting(e -> e.actor() + ": " + (e.mark() == null ? "" : "[" + e.mark() + "] ") + e.text())
                .containsExactly("Builder: [Approval asked] Asked to run a command. It waits for you.",
                        "You: Allowed the builder agent to run a command, once.",
                        "You: Allowed the builder agent to run a command, and for the rest of this run: all `aisdlc test` calls.",
                        "You: [Denied] Did not let the builder agent run a command.",
                        "Tool: The builder agent ended before you answered its request to run a command.",
                        "Tool: [Refused] Did not let the builder agent run a command.",
                        "Tool: Let the builder agent run a command: your choice for this run covers it.",
                        "Tool: Nobody could answer the request of the builder agent to run a command.",
                        "Tool: Let the builder agent run a command: reads inside the repo need no approval.");
        assertThat(all.get(3).proof()).isEqualTo("aisdlc test\nYour reason: use the fast test");
        assertThat(all.get(5).proof()).contains("git push is for people");
        assertThat(all).filteredOn(Entry::minor).hasSize(2);
    }

    private void attempt(String work, int n, String result, String ref) {
        FeatureState.Work w = s.work.computeIfAbsent(work, k -> new FeatureState.Work());
        FeatureState.Attempt a = new FeatureState.Attempt();
        a.n = n;
        a.result = result;
        a.ref = ref;
        w.attempts.add(a);
    }

    @Test
    void aFailedAttemptSaysWhyItFailedAndOnlyClaimsWhatWasKept() {
        attempt("P1-T1", 1, "unchanged", null);
        event("attempt.failed", "work", "P1-T1", "attempt", 1, "result", "unchanged");
        assertThat(last().text()).isEqualTo("The agent changed no file, so the attempt failed. No check was needed.");
        attempt("P1-T1", 2, "outside-files", "refs/x/2");
        event("attempt.failed", "work", "P1-T1", "attempt", 2, "result", "outside-files", "ref", "refs/x/2");
        assertThat(last().text()).startsWith("The agent changed only files that the task does not name")
                .endsWith("The attempt was saved, and the code put back.");
        attempt("P1-T1", 3, "red", "refs/x/3");
        event("attempt.failed", "work", "P1-T1", "attempt", 3, "result", "red", "ref", "refs/x/3", "precheck", "PC-0003",
                "missingTests", List.of("OrderTest"));
        assertThat(last().text()).startsWith("Ran the full check PC-0003. It was green, but tests that the task names did not run");
        attempt("P1-T1", 4, "red", "refs/x/4");
        event("attempt.failed", "work", "P1-T1", "attempt", 4, "result", "red", "ref", "refs/x/4");
        assertThat(last().text()).isEqualTo("Ran the full check: red. The attempt was saved, and the code put back.");
    }

    @Test
    void aFixOfAnEarlierPhaseDoesNotMoveTheFeature() {
        for (String id : List.of("P1", "P2")) {
            FeatureState.Phase p = new FeatureState.Phase();
            p.id = id;
            s.phases.add(p);
        }
        event("state.advance", "from", 7);
        event("phase.branch", "phase", "P1", "branch", "b1", "base", "main");
        event("step.issued", "id", "S-1", "kind", "agent", "agent", "aisdlc:builder", "stage", 8, "work", "P1-T1");
        event("state.advance", "from", 8, "phase", "P1");
        event("state.advance", "from", 9, "phase", "P1");
        event("state.advance", "from", 10, "phase", "P1");
        event("phase.branch", "phase", "P2", "branch", "b2", "base", "b1");
        event("fix.started", "phase", "P1", "work", "P1-fix-1", "branch", "b1");
        event("step.issued", "id", "S-2", "kind", "agent", "agent", "aisdlc:builder", "stage", 8, "work", "P1-fix-1");
        event("attempt.green", "work", "P1-fix-1", "attempt", 1);
        event("fix.done");
        event("step.issued", "id", "S-3", "kind", "agent", "agent", "aisdlc:builder", "stage", 8, "work", "P2-T1");
        event("attempt.green", "work", "P2-T1", "attempt", 1);
        assertThat(all().stream().filter(e -> !e.minor()).map(Entry::phase).toList()).containsExactly(null, "P1", "P1", "P1", "P1", "P1",
                "P2", "P1", "P1", "P1", "P2", "P2", "P2");
    }

    @Test
    void completionIsNoStage() {
        event("state.advance", "from", 12);
        event("feature.complete");
        assertThat(last().where()).isEqualTo("Completion");
        s.history.clear();
        s.mode = FeatureState.MODE_UNDERSTAND;
        event("state.advance", "from", 5);
        event("feature.complete");
        assertThat(last().where()).as("the plan is not part of an Understand only feature").isEqualTo("Completion");
        event("mode.full");
        assertThat(last().where()).isEqualTo("6 Plan");
    }

    @Test
    void theGrillerOfAQuickChangeWritesTheTechnicalRequirements() {
        event("step.issued", "id", "S-1", "kind", "agent", "agent", "aisdlc:griller", "stage", 6);
        event("step.reported", "id", "S-1");
        assertThat(last().text()).isEqualTo("Griller run 1: wrote the technical requirements.");
    }

    /** What the tool fills in is not the developer's word, and a request of a run that is over waits for nobody. */
    @Test
    void aRequestNeverPutsWordsInTheDevelopersMouth() {
        request("r1", "DENIED", ScreenPermissionBroker.DENIED);
        request("r2", "DENIED", PermissionPolicy.FAILED);
        request("r3", "WAITING", null);
        s.openStep = new FeatureState.OpenStep();
        s.openStep.id = "S-9";
        List<Entry> all = all();
        assertThat(all).extracting(e -> e.actor() + ": [" + e.mark() + "] " + e.text()).containsExactly(
                "You: [Denied] Did not let the builder agent run a command.",
                "Tool: [Refused] Did not let the builder agent run a command: the tool's own check of the request failed.",
                "Builder: [Not answered] Asked to run a command. The run ended before it was answered.");
        assertThat(all).extracting(Entry::proof).allSatisfy(p -> assertThat(p).doesNotContain("Your reason"));
    }
}
