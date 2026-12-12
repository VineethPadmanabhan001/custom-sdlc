package aisdlc.engine;

import java.util.Optional;

/**
 * A cross-stage check that runs before the stage's handler (spec section 8.3, items 1 to 7): a running precheck, a
 * pending check, a hand-edited locked document, the fix path, late answers, a revise run, questions raised since stage
 * 5. The {@link StepRegistry} keeps them in that order; the first that answers wins.
 *
 * <p>Interceptors also run for a complete feature (the fix path works on complete features, section 8.11), so each
 * checks the mode and stage it applies to. One that issues steps is their owner and gets the {@link StepOwner}
 * callbacks.
 */
public interface StepInterceptor extends StepOwner {

    /** An answer that takes precedence over the stage's handler, or empty to let the next check run. */
    Optional<Answer> before(StepContext ctx);

    @Override
    default String key() {
        return getClass().getSimpleName();
    }
}
