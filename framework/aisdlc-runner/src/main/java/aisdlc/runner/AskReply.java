package aisdlc.runner;

import java.util.Objects;

/**
 * What an {@link AskBroker} does with an {@code ask} (section 6.2). The UI's broker always says {@link #waitForDeveloper()};
 * the evals' broker answers at once (12.1).
 *
 * @param kind   the reply
 * @param text   the answer's words for {@link Kind#ANSWER}; the choice's text for {@link Kind#CHOOSE} (null when the
 *               choice needs none)
 * @param choice the choice's value for {@link Kind#CHOOSE}, else null
 */
public record AskReply(Kind kind, String text, String choice) {

    /** The replies. */
    public enum Kind {
        /** Park the run: the developer answers on the screen; the UI then calls {@code StageRunner.answered} or {@code choose}. */
        WAIT,
        /** A question: the runner records these words as the developer's answer (source {@code developer, in the UI}), then reports. */
        ANSWER,
        /** A question: the runner records the recommended answer as accepted, then reports. */
        ACCEPT_RECOMMENDED,
        /** A typed ask ({@code patch}, {@code files}, {@code tests}): the runner reports this choice, with the text. */
        CHOOSE
    }

    private static final AskReply WAIT = new AskReply(Kind.WAIT, null, null);
    private static final AskReply ACCEPT = new AskReply(Kind.ACCEPT_RECOMMENDED, null, null);

    public AskReply {
        Objects.requireNonNull(kind, "kind");
        if (kind == Kind.ANSWER && (text == null || text.isBlank())) {
            throw new IllegalArgumentException("an answer needs its words");
        }
        if (kind == Kind.CHOOSE && (choice == null || choice.isBlank())) {
            throw new IllegalArgumentException("a choice needs its value");
        }
    }

    /** The run parks until the developer answers. */
    public static AskReply waitForDeveloper() {
        return WAIT;
    }

    /** These words answer the question. */
    public static AskReply answer(String text) {
        return new AskReply(Kind.ANSWER, text, null);
    }

    /** The recommended answer is accepted. */
    public static AskReply acceptRecommended() {
        return ACCEPT;
    }

    /** This choice, with its text (null when it needs none). */
    public static AskReply choose(String choice, String text) {
        return new AskReply(Kind.CHOOSE, text, choice);
    }

    public boolean waits() {
        return kind == Kind.WAIT;
    }
}
