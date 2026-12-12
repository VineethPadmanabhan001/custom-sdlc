package aisdlc.engine;

import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A read-only view of the open step ({@code openStep} in the state): what was answered, who owns it, and the data the
 * owner kept with it when it issued the step.
 *
 * <p>The engine stores its own part of a step next to the shown answer, under the key {@value #ENGINE_KEY} of
 * {@code openStep.answer}: {@code {"owner": "<key>", "role": "<role>", "data": {...}}}. The front end never sees it:
 * an open answer shown again is read back as an {@link Answer}, which drops unknown keys.
 */
public final class OpenStepView {

    /** The key of the engine's part inside {@code openStep.answer}. */
    public static final String ENGINE_KEY = "_engine";

    private final FeatureState.OpenStep step;
    private final Answer answer;
    private final String owner;
    private final String role;
    private final Map<String, Object> data;

    private OpenStepView(FeatureState.OpenStep step) {
        this.step = step;
        this.answer = Json.mapper().convertValue(step.answer, Answer.class);
        Object raw = step.answer == null ? null : step.answer.get(ENGINE_KEY);
        Map<String, Object> engine = raw instanceof Map<?, ?> m ? cast(m) : Map.of();
        Object o = engine.get("owner");
        this.owner = o == null ? null : String.valueOf(o);
        Object r = engine.get("role");
        this.role = r == null ? null : String.valueOf(r);
        Object d = engine.get("data");
        this.data = d instanceof Map<?, ?> dm ? Collections.unmodifiableMap(new LinkedHashMap<>(cast(dm))) : Map.of();
    }

    /** The view of a state's open step, or null when none is open. */
    public static OpenStepView of(FeatureState.OpenStep step) {
        return step == null ? null : new OpenStepView(step);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cast(Map<?, ?> m) {
        return (Map<String, Object>) m;
    }

    public String id() {
        return step.id;
    }

    /** {@code agent} or {@code ask}. */
    public String kind() {
        return step.kind;
    }

    public String issuedAt() {
        return step.issuedAt;
    }

    public String leaseUntil() {
        return step.leaseUntil;
    }

    public String frontEnd() {
        return step.frontEnd;
    }

    /** The answer as it was shown (without its token). */
    public Answer answer() {
        return answer;
    }

    /** The stage the step was issued in. */
    public int stage() {
        return answer.stage == null ? -1 : answer.stage;
    }

    /**
     * The key of the owner (a {@link StepOwner} in the registry). A step written by slice 1a has none: its owner is the
     * handler of the stage it was issued in.
     */
    public String owner() {
        return owner != null ? owner : "stage-" + stage();
    }

    /** The role of an agent step (griller, planner, builder, reviewer), or null. */
    public String role() {
        return role;
    }

    /** What the owner kept with the step when it issued it (never null). */
    public Map<String, Object> data() {
        return data;
    }

    /** A string from {@link #data()}, or null. */
    public String dataString(String key) {
        Object v = data.get(key);
        return v == null ? null : String.valueOf(v);
    }

    /** An int from {@link #data()}, or the default. */
    public int dataInt(String key, int defaultValue) {
        Object v = data.get(key);
        if (v instanceof Number n) {
            return n.intValue();
        }
        try {
            return v == null ? defaultValue : Integer.parseInt(String.valueOf(v));
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    /** The work ID of the step: {@code agent.work}, else {@code data.work}, else null. */
    public String work() {
        if (answer.agent != null && answer.agent.work != null) {
            return answer.agent.work;
        }
        return dataString("work");
    }

    public boolean isAgent() {
        return Answer.AGENT.equals(step.kind);
    }

    public boolean isAsk() {
        return Answer.ASK.equals(step.kind);
    }

    /** True for a typed ask (a choice). */
    public boolean isChoice() {
        return isAsk() && answer.ask != null && answer.ask.type != null;
    }

    /** The engine's part to store with a newly issued step. */
    static Map<String, Object> enginePart(String owner, String role, Map<String, Object> data) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("owner", owner);
        if (role != null) {
            m.put("role", role);
        }
        m.put("data", data == null ? new LinkedHashMap<>() : new LinkedHashMap<>(data));
        return m;
    }
}
