package aisdlc.engine;

import java.util.Optional;

/**
 * Section 8.3, item 7. Questions raised since stage 5: an open developer question not yet asked gets an {@code ask} (1a's shape, {@link StepContext#askQuestion}); BA and API-designer questions not yet exported get a {@code human} {@code export-questions}.
 *
 * <p>A stub until WP18 replaces this file: it lets every step go on. Keep the class name and the public constructor
 * taking the {@link Engine}: {@link StepRegistry#standard} builds it by that name, in section 8.3's order.
 */
public final class RaisedQuestions implements StepInterceptor {

    public RaisedQuestions(Engine engine) {
    }

    @Override
    public Optional<Answer> before(StepContext ctx) {
        return Optional.empty();
    }
}
