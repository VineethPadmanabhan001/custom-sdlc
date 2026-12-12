package aisdlc.engine;

import java.util.Optional;

/**
 * Section 8.3, item 6. A revise run is pending ({@code plan.pendingRevise}): the planner revise run (section 8.9).
 *
 * <p>A stub until WP18 replaces this file: it lets every step go on. Keep the class name and the public constructor
 * taking the {@link Engine}: {@link StepRegistry#standard} builds it by that name, in section 8.3's order.
 */
public final class ReviseRuns implements StepInterceptor {

    public ReviseRuns(Engine engine) {
    }

    @Override
    public Optional<Answer> before(StepContext ctx) {
        return Optional.empty();
    }
}
