package aisdlc.ui;

import aisdlc.engine.Answer;
import aisdlc.runner.AskBroker;
import aisdlc.runner.AskReply;
import org.springframework.stereotype.Component;

/**
 * The UI's {@link AskBroker} (section 6.2; B-10): every {@code ask} waits for the developer. The run parks with
 * {@code WAITING_FOR_DEVELOPER}; the Q&A screen calls {@code StageRunner.answered}, and the decision panel calls
 * {@code StageRunner.choose}.
 */
@Component
public final class ScreenAskBroker implements AskBroker {

    @Override
    public AskReply onAsk(String feature, Answer ask) {
        return AskReply.waitForDeveloper();
    }
}
