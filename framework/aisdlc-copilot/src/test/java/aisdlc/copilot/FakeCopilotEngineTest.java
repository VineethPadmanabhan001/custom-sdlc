package aisdlc.copilot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.Clock;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Section 13.1 and WP29's proofs: the fake engine delivers events in order, waits on permission replies, calls the tool
 * gate, and plays each failure.
 */
class FakeCopilotEngineTest {

    private static final Duration LONG = Duration.ofMinutes(1);
    private static final String GRILLER = "aisdlc:griller";

    @TempDir
    Path repo;

    private final FakeCopilotEngine engine = new FakeCopilotEngine(Clock.fixed(Instant.parse("2026-12-13T10:00:00Z")));
    private final List<JsonNode> heard = new CopyOnWriteArrayList<>();
    private final Set<String> listenerThreads = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final EngineListener listener = (id, e) -> {
        heard.add(e);
        listenerThreads.add(Thread.currentThread().getName());
    };

    @AfterEach
    void stop() {
        engine.close();
    }

    private SessionSpec spec(ToolGate gate, PermissionGate permissions) {
        return FakeCopilotEngine.spec(repo, GRILLER, gate, permissions);
    }

    private SessionSpec spec() {
        return spec(call -> ToolDecision.noDecision(), ask -> CompletableFuture.completedFuture(PermissionReply.allowOnce()));
    }

    private static List<String> types(List<JsonNode> events) {
        return events.stream().map(EngineEvents::type).toList();
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("waited 10 s").isLessThan(end);
            Thread.sleep(5);
        }
    }

    // ---- life cycle and start failures ----

    @Test
    void nothingWorksBeforeStartOrAfterClose() {
        for (Runnable r : List.<Runnable>of(engine::status, engine::models, () -> engine.open(spec(), listener),
                () -> engine.resume("x", spec(), listener, true))) {
            assertThatThrownBy(r::run).isInstanceOfSatisfying(EngineException.class,
                    e -> assertThat(e.kind()).isEqualTo(EngineException.Kind.STOPPED));
        }
        assertThat(engine.start()).isEqualTo(FakeCopilotEngine.DEFAULT_STATUS);
        assertThat(engine.start()).isEqualTo(FakeCopilotEngine.DEFAULT_STATUS);
        assertThat(engine.starts()).isEqualTo(2);
        assertThat(engine.status().protocol()).isEqualTo(3);
        engine.models("model-tier-1", "model-tier-2");
        assertThat(engine.models()).containsExactly("model-tier-1", "model-tier-2");
        engine.close();
        engine.close();
        assertThat(engine.isClosed()).isTrue();
        assertThatThrownBy(engine::start).isInstanceOfSatisfying(EngineException.class,
                e -> assertThat(e.kind()).isEqualTo(EngineException.Kind.STOPPED));
        assertThatThrownBy(engine::status).isInstanceOf(EngineException.class);
    }

    @Test
    void eachStartFailureIsPlayedWithItsFixAndRetryWorks() {
        Map<EngineException.Kind, String> fixes = Map.of(
                EngineException.Kind.NOT_FOUND, "ui.runtime.cliPath",
                EngineException.Kind.PROTOCOL, "aisdlc doctor --probe",
                EngineException.Kind.NOT_SIGNED_IN, "copilot login",
                EngineException.Kind.START_FAILED, "could not be started");
        fixes.forEach((kind, fix) -> {
            engine.failStart(kind);
            assertThatThrownBy(engine::start).isInstanceOfSatisfying(EngineException.class, e -> {
                assertThat(e.kind()).isEqualTo(kind);
                assertThat(e.getMessage()).contains(fix);
            });
            assertThat(engine.isStarted()).isFalse();
        });
        engine.failStart(null);
        assertThat(engine.start().authenticated()).isTrue();
        assertThat(engine.starts()).isEqualTo(5);
    }

    @Test
    void anAgentWithNoScriptIsNotFound() {
        engine.start();
        SessionSpec other = FakeCopilotEngine.spec(repo, "aisdlc:nobody", call -> ToolDecision.noDecision(),
                ask -> new CompletableFuture<>());
        assertThatThrownBy(() -> engine.open(other, listener)).isInstanceOfSatisfying(EngineException.class,
                e -> assertThat(e.kind()).isEqualTo(EngineException.Kind.AGENT_NOT_FOUND));
        engine.agent(GRILLER, t -> { });
        AgentSession s = engine.open(spec(), listener);
        assertThatThrownBy(() -> engine.resume(s.id(), other, listener, true)).isInstanceOfSatisfying(
                EngineException.class, e -> assertThat(e.kind()).isEqualTo(EngineException.Kind.AGENT_NOT_FOUND));
    }

    // ---- events in order ----

    @Test
    void eventsArriveInOrderInTheSessionLogShapeOnTheEnginesThread() {
        engine.agent(GRILLER, t -> {
            t.message("Reading the brief.");
            String sub = t.subagent("aisdlc:helper", "model-tier-2");
            t.message(sub, "the helper's own words");
            t.tool("powershell").arg("command", "aisdlc test").parent(sub).output("[INFO] line 1", "[INFO] line 2")
                    .result("ok").run();
            t.usage(sub, "model-tier-2", 100, 20, 10, 5, 1, 0.5);
            t.subagentDone(sub);
            t.usage("model-tier-1", 1200, 300);
            t.message("Done: 3 questions raised.");
        });
        engine.start();
        AgentSession s = engine.open(spec(), listener);
        TurnResult r = s.send("Read the brief file at .aisdlc/local/briefs/b.md and follow it.", LONG);

        assertThat(r.outcome()).isEqualTo(TurnResult.Outcome.IDLE);
        assertThat(r.lastMessage()).as("the session's own agent, not the subagent").isEqualTo("Done: 3 questions raised.");
        assertThat(types(heard)).containsExactly("session.start", "user.message", "assistant.message",
                "tool.execution_start", "subagent.started", "assistant.message", "tool.execution_start",
                "tool.execution_partial_result", "tool.execution_partial_result", "tool.execution_complete",
                "assistant.usage", "subagent.completed", "tool.execution_complete", "assistant.usage",
                "assistant.message", "session.idle");
        Set<String> ids = new HashSet<>();
        String previous = null;
        for (JsonNode e : heard) {
            assertThat(e.fieldNames()).toIterable().containsExactly("type", "id", "timestamp", "parentId", "data");
            assertThat(e.get("timestamp").asText()).isEqualTo("2026-12-13T10:00:00Z");
            assertThat(ids.add(e.get("id").asText())).as("unique ids").isTrue();
            assertThat(e.get("parentId").isNull() ? null : e.get("parentId").asText()).isEqualTo(previous);
            previous = e.get("id").asText();
        }
        JsonNode start = heard.get(0).get("data");
        assertThat(start.get("sessionId").asText()).isEqualTo(s.id());
        assertThat(start.path("context").path("cwd").asText()).isEqualTo(repo.toString());
        JsonNode tool = heard.get(6).get("data");
        assertThat(tool.get("toolName").asText()).isEqualTo("powershell");
        assertThat(tool.get("arguments").get("command").asText()).isEqualTo("aisdlc test");
        assertThat(tool.get("parentToolCallId").asText()).isEqualTo(heard.get(4).get("data").get("toolCallId").asText());
        assertThat(heard.get(7).get("data").get("partialOutput").asText()).isEqualTo("[INFO] line 1");
        JsonNode usage = heard.get(10).get("data");
        assertThat(usage.get("model").asText()).isEqualTo("model-tier-2");
        assertThat(usage.get("inputTokens").asLong()).isEqualTo(100);
        assertThat(usage.get("cost").asDouble()).isEqualTo(0.5);
        assertThat(heard.get(13).get("data").has("parentToolCallId")).isFalse();
        assertThat(listenerThreads).as("events come on the engine's thread")
                .allSatisfy(n -> assertThat(n).startsWith("fake-copilot-"));
        FakeCopilotEngine.Session rec = engine.session(s.id());
        assertThat(rec.events()).isEqualTo(heard);
        assertThat(rec.prompts()).containsExactly("Read the brief file at .aisdlc/local/briefs/b.md and follow it.");
        assertThat(rec.results()).containsExactly(r);
    }

    @Test
    void theScriptGetsThePromptAndTheWorkspace() throws Exception {
        engine.agent(GRILLER, t -> {
            assertThat(t.prompt()).isEqualTo("Read the brief file at b.md and follow it.");
            assertThat(t.number()).isEqualTo(1);
            assertThat(t.resumed()).isFalse();
            assertThat(t.spec().agent()).isEqualTo(GRILLER);
            Files.writeString(t.workingDirectory().resolve("questions.json"), "{}", StandardCharsets.UTF_8);
        });
        engine.start();
        AgentSession s = engine.open(spec(), listener);
        assertThat(s.send("Read the brief file at b.md and follow it.", LONG).idle()).isTrue();
        assertThat(repo.resolve("questions.json")).hasContent("{}");
        assertThat(engine.problems()).isEmpty();
    }

    // ---- the tool gate ----

    @Test
    void everyToolCallGoesThroughTheGateAndADeniedOneDoesNotRun() throws Exception {
        List<ToolCall> seen = new CopyOnWriteArrayList<>();
        ToolGate gate = call -> {
            seen.add(call);
            return call.toolArgs().path("command").asText().startsWith("git push")
                    ? ToolDecision.deny("only the developer pushes") : ToolDecision.noDecision();
        };
        boolean[] pushed = {false};
        engine.agent(GRILLER, t -> {
            FakeCopilotEngine.ToolOutcome push = t.tool("powershell").arg("command", "git push origin main")
                    .does(() -> pushed[0] = true).run();
            assertThat(push.denied()).isTrue();
            assertThat(push.ran()).isFalse();
            FakeCopilotEngine.ToolOutcome edit = t.tool("edit").arg("path", "notes.md")
                    .does(() -> Files.writeString(t.workingDirectory().resolve("notes.md"), "x")).run();
            assertThat(edit.ran()).isTrue();
        });
        engine.start();
        AgentSession s = engine.open(spec(gate, ask -> new CompletableFuture<>()), listener);
        assertThat(s.send("go", LONG).idle()).isTrue();

        assertThat(pushed[0]).isFalse();
        assertThat(repo.resolve("notes.md")).exists();
        assertThat(seen).hasSize(2);
        assertThat(seen.get(0).sessionId()).isEqualTo(s.id());
        assertThat(seen.get(0).toolName()).isEqualTo("powershell");
        assertThat(seen.get(0).toolArgs().get("command").asText()).isEqualTo("git push origin main");
        assertThat(seen.get(0).cwd()).isEqualTo(repo.toString());
        FakeCopilotEngine.Session rec = engine.lastSession();
        assertThat(rec.toolCalls()).isEqualTo(seen);
        assertThat(rec.decisions()).extracting(ToolDecision::kind)
                .containsExactly(ToolDecision.Kind.DENY, ToolDecision.Kind.NO_DECISION);
        JsonNode denied = rec.events().stream().filter(e -> EngineEvents.type(e).equals("tool.execution_complete"))
                .findFirst().orElseThrow().get("data");
        assertThat(denied.get("success").asBoolean()).isFalse();
        assertThat(denied.path("error").path("message").asText()).contains("only the developer pushes");
    }

    @Test
    void aGateThatThrowsOrGivesNothingDenies() {
        List<ToolGate> broken = List.of(call -> {
            throw new IllegalStateException("broken rules");
        }, call -> null);
        for (ToolGate gate : broken) {
            engine.agent(GRILLER, t -> assertThat(t.tool("powershell").arg("command", "aisdlc test").run().denied())
                    .isTrue());
            engine.start();
            AgentSession s = engine.open(spec(gate, ask -> new CompletableFuture<>()), listener);
            assertThat(s.send("go", LONG).idle()).isTrue();
            assertThat(engine.lastSession().decisions()).singleElement()
                    .satisfies(d -> assertThat(d.reason()).startsWith("the aisdlc guard failed"));
        }
        assertThat(engine.problems()).hasSize(1);
    }

    // ---- permission requests ----

    @Test
    void aPermissionRequestWaitsForTheReplyAndIsRecorded() throws Exception {
        CompletableFuture<PermissionReply> click = new CompletableFuture<>();
        List<PermissionAsk> asked = new CopyOnWriteArrayList<>();
        PermissionGate gate = ask -> {
            asked.add(ask);
            return click;
        };
        boolean[] ran = {false};
        engine.agent(GRILLER, t -> t.tool("powershell").arg("command", "aisdlc test")
                .asks("shell", Map.of("fullCommandText", "aisdlc test", "intention", "Run the tests"))
                .does(() -> ran[0] = true).run());
        engine.start();
        AgentSession s = engine.open(spec(call -> ToolDecision.noDecision(), gate), listener);
        CompletableFuture<TurnResult> turn = CompletableFuture.supplyAsync(() -> s.send("go", LONG));

        await(() -> !asked.isEmpty());
        Thread.sleep(100);
        assertThat(turn).as("the turn waits for the developer").isNotDone();
        assertThat(ran[0]).isFalse();
        assertThat(engine.lastSession().permissions()).isEmpty();
        PermissionAsk ask = asked.get(0);
        assertThat(ask.kind()).isEqualTo("shell");
        assertThat(ask.command()).isEqualTo("aisdlc test");
        assertThat(ask.intention()).isEqualTo("Run the tests");
        assertThat(ask.sessionId()).isEqualTo(s.id());
        assertThat(ask.toolCallId()).isNotBlank();
        assertThat(ask.requestId()).isNotBlank();

        click.complete(PermissionReply.allowOnce());
        assertThat(turn.get(10, TimeUnit.SECONDS).idle()).isTrue();
        assertThat(ran[0]).isTrue();
        FakeCopilotEngine.PermissionRecord rec = engine.lastSession().permissions().get(0);
        assertThat(rec.ask()).isEqualTo(ask);
        assertThat(rec.reply()).isEqualTo(PermissionReply.allowOnce());
        assertThat(rec.gateReturnedMillis()).as("the gate returned at once").isLessThan(1000);
        assertThat(types(engine.lastSession().events())).containsSubsequence("tool.execution_start",
                "permission.requested", "permission.completed", "tool.execution_complete", "session.idle");
    }

    @Test
    void aRejectedRequestStopsTheCallAndTheAgentSeesTheReason() {
        engine.agent(GRILLER, t -> {
            FakeCopilotEngine.ToolOutcome o = t.tool("edit").arg("path", "pom.xml")
                    .asks("write", Map.of("fileName", "pom.xml")).does(() -> {
                        throw new AssertionError("must not run");
                    }).run();
            assertThat(o.rejected()).isTrue();
            assertThat(o.ran()).isFalse();
        });
        engine.start();
        AgentSession s = engine.open(spec(call -> ToolDecision.noDecision(),
                ask -> CompletableFuture.completedFuture(PermissionReply.reject("not the POM"))), listener);
        assertThat(s.send("go", LONG).idle()).isTrue();
        JsonNode done = engine.lastSession().events().stream()
                .filter(e -> EngineEvents.type(e).equals("tool.execution_complete")).findFirst().orElseThrow();
        assertThat(done.get("data").get("success").asBoolean()).isFalse();
        assertThat(done.get("data").path("error").path("message").asText()).contains("not the POM");
        assertThat(engine.lastSession().permissions()).singleElement()
                .satisfies(p -> assertThat(p.reply().kind()).isEqualTo(PermissionReply.Kind.REJECT));
    }

    @Test
    void aPermissionGateThatFailsRejects() {
        List<PermissionGate> broken = List.of(ask -> {
            throw new IllegalStateException("broken broker");
        }, ask -> null, ask -> CompletableFuture.failedFuture(new IllegalStateException("x")),
                ask -> CompletableFuture.completedFuture(null));
        for (PermissionGate gate : broken) {
            engine.agent(GRILLER, t -> assertThat(t.permission("shell", Map.of("fullCommandText", "aisdlc test")).kind())
                    .isEqualTo(PermissionReply.Kind.REJECT));
            engine.start();
            AgentSession s = engine.open(spec(call -> ToolDecision.noDecision(), gate), listener);
            assertThat(s.send("go", LONG).idle()).isTrue();
        }
    }

    // ---- failures ----

    @Test
    void aSessionErrorEndsTheTurnWithError() {
        engine.agent(GRILLER, t -> {
            t.message("trying");
            t.fail("The model call failed");
        });
        engine.start();
        AgentSession s = engine.open(spec(), listener);
        TurnResult r = s.send("go", LONG);
        assertThat(r.outcome()).isEqualTo(TurnResult.Outcome.ERROR);
        assertThat(r.error()).isEqualTo("The model call failed");
        assertThat(r.lastMessage()).isEqualTo("trying");
        assertThat(types(heard)).endsWith("session.error").doesNotContain("session.idle");
    }

    @Test
    void aHangLastsUntilAbort() throws Exception {
        CountDownLatch hanging = new CountDownLatch(1);
        engine.agent(GRILLER, t -> {
            hanging.countDown();
            t.hang();
        });
        engine.start();
        AgentSession s = engine.open(spec(), listener);
        s.abort(); // no turn: nothing happens
        CompletableFuture<TurnResult> turn = CompletableFuture.supplyAsync(() -> s.send("go", LONG));
        assertThat(hanging.await(10, TimeUnit.SECONDS)).isTrue();
        assertThatThrownBy(() -> s.send("again", LONG)).isInstanceOf(IllegalStateException.class);
        s.abort();
        s.abort();
        TurnResult r = turn.get(10, TimeUnit.SECONDS);
        assertThat(r.outcome()).isEqualTo(TurnResult.Outcome.ABORTED);
        assertThat(types(heard)).endsWith("abort");
        assertThat(engine.lastSession().aborts()).isEqualTo(3);
        // the session goes on after an abort
        engine.agent(GRILLER, t -> t.message("back"));
        assertThat(s.send("go on", LONG).lastMessage()).isEqualTo("back");
    }

    @Test
    void aHangPastTheTimeoutIsAbortedAndReportedAsTimeout() {
        engine.agent(GRILLER, FakeCopilotEngine.Turn::hang);
        engine.start();
        AgentSession s = engine.open(spec(), listener);
        TurnResult r = s.send("go", Duration.ofMillis(200));
        assertThat(r.outcome()).isEqualTo(TurnResult.Outcome.TIMEOUT);
        assertThat(r.error()).contains("did not end");
        assertThat(types(heard)).as("the turn was aborted, so no agent works on unwatched").endsWith("abort");
    }

    @Test
    void aCrashStopsTheTurnAndTheEngineAndAStartBringsItBack() {
        engine.agent(GRILLER, t -> {
            t.message("working");
            t.crash();
        });
        engine.start();
        AgentSession s = engine.open(spec(), listener);
        TurnResult r = s.send("go", LONG);
        assertThat(r.outcome()).isEqualTo(TurnResult.Outcome.ENGINE_STOPPED);
        assertThat(r.error()).contains("exited");
        assertThat(engine.isStarted()).isFalse();
        assertThatThrownBy(engine::status).isInstanceOfSatisfying(EngineException.class,
                e -> assertThat(e.kind()).isEqualTo(EngineException.Kind.STOPPED));
        assertThat(s.send("again", LONG).outcome()).as("a dead session").isEqualTo(TurnResult.Outcome.ENGINE_STOPPED);
        assertThat(engine.lastSession().results()).hasSize(2);

        engine.start();
        engine.agent(GRILLER, t -> t.message("resumed: " + t.resumed()));
        AgentSession again = engine.resume(s.id(), spec(), listener, true);
        assertThat(again.send("go", LONG).lastMessage()).isEqualTo("resumed: true");
    }

    /** Review fix M9: as the adapters do, the prompt waits for the continued turn; its idle ends only that turn. */
    @Test
    void aResumeWithPendingWorkCarriesItOnFirstAndThePromptsTurnEndsOnItsOwn() throws Exception {
        engine.agent(GRILLER, t -> t.message("the prompt's answer"));
        engine.pendingWork("kept-1", t -> {
            t.message("carrying on");
            Thread.sleep(200);
        });
        engine.start();
        AgentSession s = engine.resume("kept-1", spec(), listener, true);
        TurnResult r = s.send("Read the brief file at b.md and follow it.", LONG);
        assertThat(r.idle()).isTrue();
        assertThat(r.lastMessage()).isEqualTo("the prompt's answer");
        assertThat(types(heard)).containsExactly("session.resume", "assistant.message", "session.idle", "user.message",
                "assistant.message", "session.idle");

        // a Stop during the continued turn ends it, and the prompt's turn with it
        engine.pendingWork("kept-2", FakeCopilotEngine.Turn::hang);
        AgentSession hanging = engine.resume("kept-2", spec(), listener, true);
        CompletableFuture<TurnResult> turn = CompletableFuture.supplyAsync(() -> hanging.send("go", LONG));
        Thread.sleep(100);
        assertThat(turn).isNotDone();
        hanging.abort();
        assertThat(turn.get(10, TimeUnit.SECONDS).outcome()).isEqualTo(TurnResult.Outcome.ABORTED);
    }

    @Test
    void aCrashOrACloseFromOutsideEndsAHangingTurn() throws Exception {
        CountDownLatch hanging = new CountDownLatch(1);
        engine.agent(GRILLER, t -> {
            hanging.countDown();
            t.hang();
        });
        engine.start();
        AgentSession s = engine.open(spec(), listener);
        CompletableFuture<TurnResult> turn = CompletableFuture.supplyAsync(() -> s.send("go", LONG));
        assertThat(hanging.await(10, TimeUnit.SECONDS)).isTrue();
        engine.crash();
        assertThat(turn.get(10, TimeUnit.SECONDS).outcome()).isEqualTo(TurnResult.Outcome.ENGINE_STOPPED);

        CountDownLatch hanging2 = new CountDownLatch(1);
        engine.agent(GRILLER, t -> {
            hanging2.countDown();
            t.hang();
        });
        engine.start();
        AgentSession s2 = engine.open(spec(), listener);
        CompletableFuture<TurnResult> turn2 = CompletableFuture.supplyAsync(() -> s2.send("go", LONG));
        assertThat(hanging2.await(10, TimeUnit.SECONDS)).isTrue();
        engine.close();
        assertThat(turn2.get(10, TimeUnit.SECONDS).outcome()).isEqualTo(TurnResult.Outcome.ENGINE_STOPPED);
        assertThatThrownBy(() -> engine.open(spec(), listener)).isInstanceOf(EngineException.class);
    }

    @Test
    void closingTheSessionAbortsItsTurn() throws Exception {
        CountDownLatch hanging = new CountDownLatch(1);
        engine.agent(GRILLER, t -> {
            hanging.countDown();
            t.hang();
        });
        engine.start();
        AgentSession s = engine.open(spec(), listener);
        CompletableFuture<TurnResult> turn = CompletableFuture.supplyAsync(() -> s.send("go", LONG));
        assertThat(hanging.await(10, TimeUnit.SECONDS)).isTrue();
        s.close();
        s.close();
        assertThat(turn.get(10, TimeUnit.SECONDS).outcome()).isEqualTo(TurnResult.Outcome.ABORTED);
        assertThatThrownBy(() -> s.send("go", LONG)).isInstanceOf(IllegalStateException.class);
        assertThat(engine.lastSession().isClosed()).isTrue();
    }

    @Test
    void aScriptThatThrowsIsASessionErrorAndKeptAsAProblem() {
        engine.agent(GRILLER, t -> {
            throw new java.io.IOException("disk full");
        });
        engine.start();
        TurnResult r = engine.open(spec(), listener).send("go", LONG);
        assertThat(r.outcome()).isEqualTo(TurnResult.Outcome.ERROR);
        assertThat(r.error()).contains("disk full");
        assertThat(engine.problems()).singleElement().isInstanceOf(java.io.IOException.class);
    }

    @Test
    void resumeFindsAKnownSessionAndRefusesAnUnknownOne() {
        engine.agent(GRILLER, t -> t.message(t.resumed() + " " + t.number()));
        engine.start();
        AgentSession first = engine.open(spec(), listener);
        first.close();
        AgentSession again = engine.resume(first.id(), spec(), listener, true);
        assertThat(again.id()).isEqualTo(first.id());
        assertThat(again.send("go", LONG).lastMessage()).isEqualTo("true 1");
        FakeCopilotEngine.Session rec = engine.lastSession();
        assertThat(rec.resumed()).isTrue();
        assertThat(rec.continuePendingWork()).isTrue();
        assertThat(rec.eventTypes()).startsWith("session.resume");

        engine.knownSession("from-before-the-restart");
        assertThat(engine.resume("from-before-the-restart", spec(), listener, false).id())
                .isEqualTo("from-before-the-restart");
        assertThat(engine.lastSession().continuePendingWork()).isFalse();
        assertThatThrownBy(() -> engine.resume("never-seen", spec(), listener, true)).isInstanceOfSatisfying(
                EngineException.class, e -> assertThat(e.kind()).isEqualTo(EngineException.Kind.START_FAILED));
    }

    @Test
    void theAgentsListShowsAClash() {
        engine.agent(GRILLER, t -> { }).agent("aisdlc:planner", t -> { });
        engine.start();
        AgentSession s = engine.open(spec(), listener);
        assertThat(s.agents()).containsExactly(GRILLER, "aisdlc:planner");
        engine.listAgents(GRILLER, GRILLER);
        assertThat(s.agents()).containsExactly(GRILLER, GRILLER);
    }

    @Test
    void aTurnNeedsATimeout() {
        engine.agent(GRILLER, t -> { });
        engine.start();
        AgentSession s = engine.open(spec(), listener);
        assertThatThrownBy(() -> s.send("go", Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> s.send("go", null)).isInstanceOf(IllegalArgumentException.class);
    }
}
