package aisdlc.engine;

import java.util.Optional;

/**
 * Section 8.3, item 2: a reported agent attempt has a pending check ({@code work.<id>.pendingCheck}). Runs it now
 * through the {@link AttemptLoop}. This also resumes a {@code step --after} that the CLI cut off.
 */
public final class PendingChecks implements StepInterceptor {

    public PendingChecks(Engine engine) {
    }

    @Override
    public Optional<Answer> before(StepContext ctx) {
        return ctx.attempts().resume(ctx);
    }
}
