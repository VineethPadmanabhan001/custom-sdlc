package aisdlc.engine;

/**
 * Something that issues steps ({@code agent} or {@code ask} answers) and is told what became of them: a stage
 * handler, an interceptor, or the {@link AttemptLoop}. The engine stores the owner's {@link #key()} with each open
 * step and hands the report, an abandon or an expired lease back to that owner.
 *
 * <p>All three callbacks run with the state lock free. They change the state through {@link StepContext#update}.
 */
public interface StepOwner {

    /**
     * A key unique in the {@link StepRegistry}. It is stored in the open step and in pending checks, so it must stay
     * the same across versions. Stage handlers default to {@code stage-<n>}, interceptors to their simple class name.
     */
    String key();

    /**
     * An agent step this owner issued was reported ({@code --after}), or adopted ({@code --abandon --adopt}). Read the
     * agent's results from its files here.
     *
     * @return null when the result is acceptable; otherwise a problem text, which the engine answers as
     *         {@code stop} {@code invalid-result} (the run ends)
     */
    default String afterAgent(StepContext ctx, OpenStepView step, AfterReport report) {
        return null;
    }

    /**
     * A typed ask this owner issued was answered with a choice. The engine has already checked the token, that the
     * choice is one of the ask's, and that a {@code needsText} choice came with a text. Validate it further and record
     * it; throw an {@link aisdlc.core.AisdlcException} to refuse the report (the step then stays open).
     */
    default void afterChoice(StepContext ctx, OpenStepView step, AfterReport report) {
    }

    /**
     * A step this owner issued was abandoned ({@code step --abandon}, human-only) or its lease expired
     * ({@code adopt} false). It is not counted (N-20). For agent steps the engine has already saved and restored the
     * tree (non-attempt steps) or let the {@link AttemptLoop} do it (attempt steps); undo here only what the owner
     * recorded when it issued the step. With {@code adopt}, {@link #afterAgent} has already run.
     */
    default void onAbandon(StepContext ctx, OpenStepView step, boolean adopt) {
    }
}
