package aisdlc.runner;

import aisdlc.engine.Answer;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/**
 * An {@link AskBroker} for tests: it answers by a rule, {@code WAIT} by default (the UI's behaviour), and keeps every ask
 * it was given.
 */
public final class ScriptedAsks implements AskBroker {

    private final List<Answer> seen = new CopyOnWriteArrayList<>();
    private volatile Function<Answer, AskReply> rule;

    public ScriptedAsks(Function<Answer, AskReply> rule) {
        this.rule = Objects.requireNonNull(rule, "rule");
    }

    /** Every ask waits for the developer, as the UI's broker does. */
    public static ScriptedAsks waiting() {
        return new ScriptedAsks(a -> AskReply.waitForDeveloper());
    }

    /** Decisions get {@code accept}; questions wait. */
    public static ScriptedAsks acceptingChoices() {
        return new ScriptedAsks(a -> a.isChoice() ? AskReply.choose("accept", null) : AskReply.waitForDeveloper());
    }

    /** Questions get their recommended answer, decisions {@code accept}: the evals' fallback (12.1). */
    public static ScriptedAsks acceptingAll() {
        return new ScriptedAsks(a -> a.isChoice() ? AskReply.choose("accept", null) : AskReply.acceptRecommended());
    }

    /** Replaces the rule. */
    public ScriptedAsks rule(Function<Answer, AskReply> newRule) {
        this.rule = Objects.requireNonNull(newRule, "rule");
        return this;
    }

    @Override
    public AskReply onAsk(String feature, Answer ask) {
        seen.add(ask);
        return rule.apply(ask);
    }

    /** Every ask given, in order. */
    public List<Answer> seen() {
        return List.copyOf(seen);
    }
}
