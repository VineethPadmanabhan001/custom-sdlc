package aisdlc.copilot.legacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.copilot.EngineException;
import aisdlc.copilot.EngineListener;
import aisdlc.copilot.TurnResult;
import com.github.copilot.generated.SessionEvent;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * The turn logic of {@link LegacySdkEngine.LegacySession} (section 5.1, {@code AgentSession.send}), driven offline: the
 * SDK session is a fake {@code Remote}, and the events are fixture JSON read into the SDK's own event classes.
 */
@Timeout(30)
class LegacySessionTest {

    private static final Duration LONG = Duration.ofSeconds(20);
    private static final String PROMPT = "Read the brief file at docs/aisdlc/f/briefs/grill.md and follow it.";

    /** An SDK event of the CLI's wire form. */
    static SessionEvent event(String type, String data) {
        return LegacySdkEngine.parseEvent("{\"type\":\"" + type + "\",\"id\":\"" + UUID.randomUUID()
                + "\",\"timestamp\":\"2026-12-13T10:00:00.000Z\",\"parentId\":null,\"data\":" + data + "}");
    }

    /** The SDK session as the fake CLI plays it: each prompt runs the script on another thread. */
    static final class FakeRemote implements LegacySdkEngine.LegacySession.Remote {
        volatile LegacySdkEngine.LegacySession session;
        final List<String> prompts = new CopyOnWriteArrayList<>();
        final AtomicInteger aborts = new AtomicInteger();
        final AtomicInteger closes = new AtomicInteger();
        volatile Consumer<FakeRemote> script = r -> { };
        volatile boolean answersAbort = true;
        volatile CompletableFuture<?> sendResult = CompletableFuture.completedFuture("message-1");

        @Override
        public CompletableFuture<?> send(String prompt) {
            prompts.add(prompt);
            Consumer<FakeRemote> s = script;
            CompletableFuture.runAsync(() -> s.accept(this));
            return sendResult;
        }

        @Override
        public CompletableFuture<?> abort() {
            aborts.incrementAndGet();
            if (answersAbort) {
                CompletableFuture.runAsync(() -> emit("abort", "{}"));
            }
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public List<String> agents() {
            return List.of("aisdlc:griller", "explore", "aisdlc:griller");
        }

        @Override
        public void close() {
            closes.incrementAndGet();
        }

        void emit(String type, String data) {
            session.onEvent(event(type, data));
        }
    }

    private final FakeRemote remote = new FakeRemote();
    private final AtomicReference<String> gone = new AtomicReference<>();
    private final List<String> seen = new CopyOnWriteArrayList<>();
    private final List<LegacySdkEngine.LegacySession> closedSessions = new CopyOnWriteArrayList<>();

    private LegacySdkEngine.LegacySession open() {
        return open((id, e) -> seen.add(id + " " + e.path("type").asText()));
    }

    private LegacySdkEngine.LegacySession open(EngineListener listener) {
        LegacySdkEngine.LegacySession s = new LegacySdkEngine.LegacySession(null, listener, gone::get,
                Duration.ofMillis(300), Duration.ofMillis(20), closedSessions::add);
        remote.session = s;
        s.attach(remote, "s-1");
        return s;
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void aTurnEndsIdleWithTheLastMessageOfTheSessionsOwnAgent() {
        LegacySdkEngine.LegacySession s = open();
        remote.script = r -> {
            r.emit("user.message", "{\"content\":\"" + PROMPT + "\"}");
            r.emit("assistant.message", "{\"messageId\":\"m-1\",\"content\":\"Raised 3 questions.\"}");
            r.emit("assistant.message", "{\"messageId\":\"m-2\",\"content\":\"from the builder\","
                    + "\"parentToolCallId\":\"task-1\"}");
            r.emit("assistant.message_delta", "{\"messageId\":\"m-3\",\"deltaContent\":\"Do\"}");
            r.emit("session.idle", "{}");
        };
        TurnResult r = s.send(PROMPT, LONG);
        assertThat(r.outcome()).isEqualTo(TurnResult.Outcome.IDLE);
        assertThat(r.lastMessage()).as("a subagent's message is not the session's own").isEqualTo("Raised 3 questions.");
        assertThat(remote.prompts).containsExactly(PROMPT);
        assertThat(seen).as("every event reaches the listener before the turn returns; deltas are dropped (O-88)")
                .containsExactly("s-1 user.message", "s-1 assistant.message", "s-1 assistant.message",
                        "s-1 session.idle");
        assertThat(s.id()).isEqualTo("s-1");
    }

    // ---- M9: a resume with pending work ----

    /** The CLI carries on the interrupted turn after the resume; its idle must not end the hand-off prompt's turn. */
    @Test
    void afterAResumeWithPendingWorkThePromptWaitsForTheContinuedTurnAndItsIdleEndsNothing() {
        LegacySdkEngine.LegacySession s = open();
        s.continuePendingWork(Duration.ofSeconds(5));
        AtomicReference<Boolean> continuedEndedFirst = new AtomicReference<>();
        remote.script = r -> {
            continuedEndedFirst.set(seen.contains("s-1 session.idle"));
            r.emit("user.message", "{\"content\":\"" + PROMPT + "\"}");
            r.emit("assistant.message", "{\"messageId\":\"m-9\",\"content\":\"Raised 3 questions.\"}");
            r.emit("session.idle", "{}");
        };
        CompletableFuture.runAsync(() -> {
            sleep(100);
            remote.emit("assistant.message", "{\"messageId\":\"m-1\",\"content\":\"Carrying on where I stopped.\"}");
            sleep(300);
            remote.emit("session.idle", "{}");
        });

        TurnResult r = s.send(PROMPT, LONG);

        assertThat(r.outcome()).isEqualTo(TurnResult.Outcome.IDLE);
        assertThat(r.lastMessage()).as("the prompt's turn, not the continued one").isEqualTo("Raised 3 questions.");
        assertThat(continuedEndedFirst.get()).as("the prompt went after the continued turn ended").isTrue();
        assertThat(seen).containsSubsequence("s-1 assistant.message", "s-1 session.idle", "s-1 user.message",
                "s-1 assistant.message", "s-1 session.idle");
        assertThat(remote.prompts).containsExactly(PROMPT);
    }

    @Test
    void afterAResumeWithNothingPendingThePromptGoesOnceTheGracePassed() {
        LegacySdkEngine.LegacySession s = open();
        s.continuePendingWork(Duration.ofMillis(200));
        remote.emit("session.idle", "{}"); // the resume's own idle, before any work: it ends nothing
        remote.script = r -> {
            r.emit("assistant.message", "{\"messageId\":\"m-1\",\"content\":\"Done.\"}");
            r.emit("session.idle", "{}");
        };
        long t0 = System.nanoTime();
        TurnResult r = s.send(PROMPT, LONG);
        assertThat(r.outcome()).isEqualTo(TurnResult.Outcome.IDLE);
        assertThat(r.lastMessage()).isEqualTo("Done.");
        assertThat(Duration.ofNanos(System.nanoTime() - t0)).isGreaterThanOrEqualTo(Duration.ofMillis(150));
        // the next turn does not wait
        long t1 = System.nanoTime();
        assertThat(s.send(PROMPT, LONG).outcome()).isEqualTo(TurnResult.Outcome.IDLE);
        assertThat(Duration.ofNanos(System.nanoTime() - t1)).isLessThan(Duration.ofMillis(150));
    }

    @Test
    void stopDuringTheContinuedTurnAbortsItAndNoPromptGoes() throws Exception {
        LegacySdkEngine.LegacySession s = open();
        s.continuePendingWork(Duration.ofSeconds(5));
        remote.emit("tool.execution_start", "{\"toolCallId\":\"c-1\",\"toolName\":\"powershell\"}");
        CompletableFuture<TurnResult> turn = CompletableFuture.supplyAsync(() -> s.send(PROMPT, LONG));
        sleep(200);
        assertThat(turn).isNotDone();
        s.abort();
        TurnResult r = turn.get(10, java.util.concurrent.TimeUnit.SECONDS);
        assertThat(r.outcome()).isEqualTo(TurnResult.Outcome.ABORTED);
        assertThat(remote.aborts.get()).isPositive();
        assertThat(remote.prompts).isEmpty();
    }

    @Test
    void sessionErrorEndsTheTurnWithItsMessage() {
        LegacySdkEngine.LegacySession s = open();
        remote.script = r -> r.emit("session.error", "{\"errorType\":\"model\",\"message\":\"The model call failed\"}");
        TurnResult r = s.send(PROMPT, LONG);
        assertThat(r.outcome()).isEqualTo(TurnResult.Outcome.ERROR);
        assertThat(r.error()).isEqualTo("The model call failed");
    }

    @Test
    void sessionShutdownEndsTheTurnAsAStoppedEngine() {
        LegacySdkEngine.LegacySession s = open();
        remote.script = r -> r.emit("session.shutdown", "{}");
        assertThat(s.send(PROMPT, LONG).outcome()).isEqualTo(TurnResult.Outcome.ENGINE_STOPPED);
    }

    @Test
    void abortEndsTheTurnAtTheAbortEvent() {
        LegacySdkEngine.LegacySession s = open();
        remote.script = r -> {
            r.emit("assistant.message", "{\"messageId\":\"m-1\",\"content\":\"Working on it.\"}");
            sleep(100);
            r.session.abort();
        };
        TurnResult r = s.send(PROMPT, LONG);
        assertThat(r.outcome()).isEqualTo(TurnResult.Outcome.ABORTED);
        assertThat(r.lastMessage()).isEqualTo("Working on it.");
        assertThat(remote.aborts.get()).isEqualTo(1);
        assertThat(seen).contains("s-1 abort");
    }

    @Test
    void anAbortTheEngineDoesNotAnswerStillEndsTheTurn() {
        LegacySdkEngine.LegacySession s = open();
        remote.answersAbort = false;
        remote.script = r -> {
            sleep(50);
            r.session.abort();
        };
        long t0 = System.nanoTime();
        TurnResult r = s.send(PROMPT, LONG);
        assertThat(r.outcome()).isEqualTo(TurnResult.Outcome.ABORTED);
        assertThat(Duration.ofNanos(System.nanoTime() - t0)).isLessThan(Duration.ofSeconds(10));
    }

    @Test
    void theTimeoutAbortsTheTurnFirst() {
        LegacySdkEngine.LegacySession s = open();
        TurnResult r = s.send(PROMPT, Duration.ofMillis(200));
        assertThat(r.outcome()).isEqualTo(TurnResult.Outcome.TIMEOUT);
        assertThat(r.error()).contains("did not end within");
        assertThat(remote.aborts.get()).as("no agent goes on working unwatched (O-89)").isEqualTo(1);
    }

    @Test
    void theCliGoingAwayEndsTheTurn() {
        LegacySdkEngine.LegacySession s = open();
        remote.script = r -> {
            sleep(100);
            gone.set(LegacySdkEngine.EXITED);
        };
        TurnResult r = s.send(PROMPT, LONG);
        assertThat(r.outcome()).isEqualTo(TurnResult.Outcome.ENGINE_STOPPED);
        assertThat(r.error()).isEqualTo(LegacySdkEngine.EXITED);
    }

    @Test
    void closingTheEngineEndsTheTurnAtOnce() {
        LegacySdkEngine.LegacySession s = open();
        remote.script = r -> {
            sleep(100);
            r.session.engineGone(LegacySdkEngine.CLOSED);
        };
        TurnResult r = s.send(PROMPT, LONG);
        assertThat(r.outcome()).isEqualTo(TurnResult.Outcome.ENGINE_STOPPED);
        assertThat(r.error()).isEqualTo(LegacySdkEngine.CLOSED);
        assertThat(s.send(PROMPT, LONG).outcome()).as("and every later turn at once")
                .isEqualTo(TurnResult.Outcome.ENGINE_STOPPED);
        assertThat(remote.prompts).hasSize(1);
        assertThatThrownBy(s::agents).isInstanceOfSatisfying(EngineException.class,
                e -> assertThat(e.kind()).isEqualTo(EngineException.Kind.STOPPED));
    }

    @Test
    void aStoppedEngineEndsTheTurnBeforeThePromptIsSent() {
        LegacySdkEngine.LegacySession s = open();
        gone.set(LegacySdkEngine.EXITED);
        assertThat(s.send(PROMPT, LONG).outcome()).isEqualTo(TurnResult.Outcome.ENGINE_STOPPED);
        assertThat(remote.prompts).isEmpty();
    }

    @Test
    void aPromptTheEngineRefusesIsAnError() {
        LegacySdkEngine.LegacySession s = open();
        remote.sendResult = CompletableFuture.failedFuture(new IllegalStateException("not connected"));
        TurnResult r = s.send(PROMPT, LONG);
        assertThat(r.outcome()).isEqualTo(TurnResult.Outcome.ERROR);
        assertThat(r.error()).isEqualTo("the prompt could not be sent: not connected");
    }

    @Test
    void oneTurnAtATimeAndNoneAfterClose() throws Exception {
        LegacySdkEngine.LegacySession s = open();
        CompletableFuture<TurnResult> first = CompletableFuture.supplyAsync(() -> s.send(PROMPT, LONG));
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (remote.prompts.isEmpty() && System.nanoTime() < end) {
            sleep(10);
        }
        assertThatThrownBy(() -> s.send(PROMPT, LONG)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already running");
        s.close();
        TurnResult r = first.get(10, TimeUnit.SECONDS);
        assertThat(r.outcome()).as("close aborts the running turn").isEqualTo(TurnResult.Outcome.ABORTED);
        assertThat(remote.aborts.get()).isGreaterThanOrEqualTo(1);
        assertThat(remote.closes.get()).isEqualTo(1);
        assertThat(closedSessions).containsExactly(s);
        assertThatThrownBy(() -> s.send(PROMPT, LONG)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("closed");
        s.close();
        assertThat(remote.closes.get()).isEqualTo(1);
        int before = seen.size();
        remote.emit("session.idle", "{}");
        assertThat(seen).as("no events after close").hasSize(before);
        assertThatThrownBy(() -> s.send(PROMPT, Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void abortWithNoTurnDoesNothing() {
        LegacySdkEngine.LegacySession s = open();
        s.abort();
        s.abort();
        assertThat(remote.aborts.get()).isZero();
    }

    @Test
    void theSessionIdComesFromSessionStartUntilTheSessionIsOpen() {
        List<String> ids = new ArrayList<>();
        LegacySdkEngine.LegacySession s = new LegacySdkEngine.LegacySession(null, (id, e) -> ids.add(id), () -> null,
                Duration.ofMillis(300), Duration.ofMillis(20), null);
        s.onEvent(event("session.start", "{\"sessionId\":\"s-7\",\"copilotVersion\":\"1.0.96\"}"));
        assertThat(s.id()).isEqualTo("s-7");
        assertThat(ids).containsExactly("s-7");
        s.attach(remote, "s-7");
        assertThat(s.id()).isEqualTo("s-7");
    }

    @Test
    void aListenerThatThrowsDoesNotStopTheTurn() {
        LegacySdkEngine.LegacySession s = open((id, e) -> {
            throw new IllegalStateException("broken listener");
        });
        remote.script = r -> r.emit("session.idle", "{}");
        assertThat(s.send(PROMPT, LONG).outcome()).isEqualTo(TurnResult.Outcome.IDLE);
    }

    @Test
    void theAgentsAreAsTheEngineListsThem() {
        assertThat(open().agents()).containsExactly("aisdlc:griller", "explore", "aisdlc:griller");
    }
}
