package aisdlc.runner;

import aisdlc.engine.Answer;

/**
 * Who answers an {@code ask} (section 6.2): a question (1a's shape, {@code ask.questionId}) or a typed ask
 * ({@code ask.type} {@code patch}, {@code files}, {@code tests}; 1b 8.1).
 *
 * <ul>
 *   <li><b>The UI</b> (WP34's {@code ScreenAskBroker}) answers {@link AskReply#waitForDeveloper()}: the run parks with
 *       {@code WAITING_FOR_DEVELOPER}; the Q&A screen or the decision panel later calls {@code StageRunner.answered} or
 *       {@code StageRunner.choose}.</li>
 *   <li><b>The evals</b> (WP38's {@code EvalAskBroker}) answer at once: scripted words, the recommended answer, or
 *       {@code accept}.</li>
 * </ul>
 *
 * <p>Called on the runner thread, never on an engine thread. The answer has no token. A broker that throws or returns
 * null counts as {@code WAIT}.
 */
@FunctionalInterface
public interface AskBroker {

    /** Every ask waits for the developer: the UI's behaviour. */
    AskBroker WAIT = (feature, ask) -> AskReply.waitForDeveloper();

    AskReply onAsk(String feature, Answer ask);
}
