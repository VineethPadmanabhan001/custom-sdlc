package aisdlc.engine;

import java.util.Optional;

/**
 * Section 8.3, item 4. A phase fix is pending ({@code fix} is set): the fix path (section 8.8). Its attempts go through the {@link AttemptLoop}, so the real class also implements {@link AttemptOwner}.
 *
 * <p>A stub until WP21 replaces this file: it lets every step go on. Keep the class name and the public constructor
 * taking the {@link Engine}: {@link StepRegistry#standard} builds it by that name, in section 8.3's order.
 */
public final class FixPath implements StepInterceptor {

    public FixPath(Engine engine) {
    }

    @Override
    public Optional<Answer> before(StepContext ctx) {
        return Optional.empty();
    }
}
