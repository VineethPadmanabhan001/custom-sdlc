package aisdlc.ui;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** Sections 7.2, 8.6 and 9.11 (O-66): waiting requests, and USER_NOT_AVAILABLE at shutdown. */
class WaitingApprovalsTest {

    /** Stands for the permission reply type of aisdlc-copilot (WP29), which this module does not see yet. */
    enum Reply { ALLOW_ONCE, REJECT, USER_NOT_AVAILABLE }

    private final Clock.Manual clock = Clock.manual(Instant.parse("2026-12-13T10:00:00Z"));
    private final WaitingApprovals approvals = new WaitingApprovals(clock);

    @Test
    void aRequestWaitsUntilItsReplyCompletes() {
        AtomicInteger changes = new AtomicInteger();
        approvals.onChange(changes::incrementAndGet);
        CompletableFuture<Reply> reply = new CompletableFuture<>();
        approvals.add("req-1", "0123456789ab", "order-status", reply, Reply.USER_NOT_AVAILABLE);
        assertThat(approvals.count()).isEqualTo(1);
        assertThat(approvals.list()).singleElement().satisfies(e -> {
            assertThat(e.requestId()).isEqualTo("req-1");
            assertThat(e.repoId()).isEqualTo("0123456789ab");
            assertThat(e.feature()).isEqualTo("order-status");
            assertThat(e.since()).isEqualTo(clock.now());
        });
        assertThat(changes).hasValue(1);

        reply.complete(Reply.ALLOW_ONCE); // the developer's click
        assertThat(approvals.count()).isZero();
        assertThat(changes).hasValue(2);
    }

    @Test
    void oldestFirstAndPerFeature() {
        approvals.add("b", "0123456789ab", "one", new CompletableFuture<>(), Reply.USER_NOT_AVAILABLE);
        clock.advance(Duration.ofSeconds(5));
        approvals.add("a", "0123456789ab", "two", new CompletableFuture<>(), Reply.USER_NOT_AVAILABLE);
        assertThat(approvals.list()).extracting(WaitingApprovals.Entry::requestId).containsExactly("b", "a");
        assertThat(approvals.list("0123456789ab", "two")).extracting(WaitingApprovals.Entry::requestId)
                .containsExactly("a");
    }

    @Test
    void shutdownAnswersEveryWaitingRequestUserNotAvailable() {
        CompletableFuture<Reply> one = new CompletableFuture<>();
        CompletableFuture<Reply> two = new CompletableFuture<>();
        CompletableFuture<Reply> answered = new CompletableFuture<>();
        approvals.add("1", "0123456789ab", "f", one, Reply.USER_NOT_AVAILABLE);
        approvals.add("2", "0123456789ab", "f", two, Reply.USER_NOT_AVAILABLE);
        approvals.add("3", "0123456789ab", "f", answered, Reply.USER_NOT_AVAILABLE);
        answered.complete(Reply.REJECT);

        assertThat(approvals.answerAllNotAvailable()).isEqualTo(2);
        assertThat(one).isCompletedWithValue(Reply.USER_NOT_AVAILABLE);
        assertThat(two).isCompletedWithValue(Reply.USER_NOT_AVAILABLE);
        assertThat(answered).isCompletedWithValue(Reply.REJECT);
        assertThat(approvals.count()).isZero();

        // after shutdown began, a new request gets the answer at once
        CompletableFuture<Reply> late = new CompletableFuture<>();
        approvals.add("4", "0123456789ab", "f", late, Reply.USER_NOT_AVAILABLE);
        assertThat(late).isCompletedWithValue(Reply.USER_NOT_AVAILABLE);
        assertThat(approvals.count()).isZero();
    }

    @Test
    void aFailingListenerDoesNotBlockAnApproval() {
        approvals.onChange(() -> {
            throw new IllegalStateException("listener");
        });
        CompletableFuture<Reply> reply = new CompletableFuture<>();
        approvals.add("1", "0123456789ab", "f", reply, Reply.USER_NOT_AVAILABLE);
        reply.complete(Reply.ALLOW_ONCE);
        assertThat(approvals.count()).isZero();
    }
}
