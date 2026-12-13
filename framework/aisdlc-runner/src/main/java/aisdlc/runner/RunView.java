package aisdlc.runner;

import aisdlc.core.Json;
import aisdlc.engine.Answer;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Where a feature's run stands, as the timeline, the notifications and the evals see it (slice 1c, section 6.1).
 *
 * <p><b>It never holds a step token.</b> {@code answer} is a copy of the engine's {@link Answer} with {@code token} set to
 * null, made by the constructor; only the step ID ({@code answer.id}) is shown (6.3).
 *
 * @param feature      the feature
 * @param status       what the runner is doing for it
 * @param answer       the answer the status is about, without its token: the agent step that runs or failed, the ask
 *                     that waits, the open step held elsewhere or to be resumed, or the last {@code human}, {@code stop} or
 *                     {@code done}; null when there is none
 * @param agent        the qualified agent of an agent step ({@code aisdlc:griller}), else null
 * @param sdkSessionId the SDK session the agent runs in, else null
 * @param reason       one line for people: the engine's message, the fix for an engine problem, the result of a button;
 *                     null when there is nothing to say
 * @param since        when the status began
 * @param otherFeature the feature whose run blocks this one (another feature's run is open in the repo, 6.3), else null
 */
public record RunView(String feature, Status status, Answer answer, String agent, String sdkSessionId, String reason,
                      Instant since, String otherFeature) {

    /** What the runner is doing for a feature (6.1). */
    public enum Status {
        /** Nothing runs. {@code answer} is the last {@code human}, {@code stop} or {@code done}, if any. */
        IDLE,
        /** The runner calls the step engine (which may run a precheck), or the call is queued. */
        STEPPING,
        /** An agent step's session runs a turn. */
        AGENT_RUNNING,
        /** An {@code ask} waits for the developer: a question on the Q&A screen, or a decision. */
        WAITING_FOR_DEVELOPER,
        /** An agent runs, and at least one of its permission requests waits for the developer. */
        WAITING_FOR_APPROVAL,
        /** The CLI holds the open step, or runs a precheck: <b>Watch it</b> and <b>Abandon it</b>. */
        HELD_ELSEWHERE,
        /** The engine could not start, the agent was not found, or the turn did not end idle: <b>Retry</b> or <b>Abandon</b>. */
        ENGINE_PROBLEM,
        /** An open {@code ui} step whose token this runner does not hold (the UI restarted): <b>Resume</b> or <b>Abandon</b>. */
        NEEDS_RESUME;

        /** True when nothing moves until someone acts: every status but {@code STEPPING}, {@code AGENT_RUNNING} and {@code WAITING_FOR_APPROVAL}. */
        public boolean settled() {
            return this != STEPPING && this != AGENT_RUNNING && this != WAITING_FOR_APPROVAL;
        }
    }

    public RunView {
        Objects.requireNonNull(status, "status");
        answer = withoutToken(answer);
    }

    /** A copy of the answer with no token (null for null). The original is not changed. */
    public static Answer withoutToken(Answer answer) {
        if (answer == null) {
            return null;
        }
        Answer copy = Json.mapper().convertValue(answer, Answer.class);
        copy.token = null;
        return copy;
    }

    /** The step ID of {@link #answer()}, or null. */
    public String stepId() {
        return answer == null ? null : answer.id;
    }

    /** The kind of {@link #answer()} ({@code agent}, {@code ask}, {@code human}, {@code stop}, {@code done}), or null. */
    public String answerKind() {
        return answer == null ? null : answer.kind;
    }

    /** True when the status is {@linkplain Status#settled() settled}. */
    public boolean settled() {
        return status.settled();
    }

    /** The data of the SSE {@code answer} event (10.5): keys in a fixed order, no token. */
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("feature", feature);
        m.put("status", status.name());
        m.put("answer", answer == null ? null : Json.mapper().convertValue(answer, Map.class));
        m.put("agent", agent);
        m.put("sdkSessionId", sdkSessionId);
        m.put("reason", reason);
        m.put("since", since == null ? null : since.toString());
        m.put("otherFeature", otherFeature);
        return m;
    }

    /** One compact JSON line (the jar's {@code Json.compact}). */
    public String json() {
        return Json.compact(toMap());
    }
}
