package aisdlc.ui.web.stages;

import aisdlc.engine.Lifecycle;
import aisdlc.ui.web.features.FeatureTargets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What one request shows on a stage's page beside the feature's state (UI redesign plan, step 3): the stage and the phase
 * of the address, a result or a refusal, and the parts a screen's controller brings itself (a refused form with the typed
 * text, a report). Everything else {@link StagePages} reads.
 */
public final class StageRequest {

    final FeatureTargets.Target target;
    /** The stage of the address, or null for the current one. */
    final Integer stage;
    String phase;
    String track;
    String resultCode;
    String resultText;
    String refusal;
    Lifecycle.Moved moved;
    String overrideReason;
    final Map<String, Object> parts = new LinkedHashMap<>();

    private StageRequest(FeatureTargets.Target target, Integer stage) {
        this.target = target;
        this.stage = stage;
    }

    /** The page of the current stage. */
    public static StageRequest current(FeatureTargets.Target t) {
        return new StageRequest(t, null);
    }

    /** The page of this stage. */
    public static StageRequest of(FeatureTargets.Target t, int stage) {
        return new StageRequest(t, stage);
    }

    /** The phase of the address; anything that is not one of the feature's phases shows the current one. */
    public StageRequest phase(String p) {
        this.phase = p;
        return this;
    }

    /** The question track of the address. */
    public StageRequest track(String t) {
        this.track = t;
        return this;
    }

    /** The result code of the address ({@code ?result=}); a code the page does not know shows nothing. */
    public StageRequest result(String code) {
        this.resultCode = code;
        return this;
    }

    /** What a request answered at once, without a redirect, did. */
    public StageRequest said(String text) {
        this.resultText = text;
        return this;
    }

    /** A refusal's one line. */
    public StageRequest refusal(String message) {
        this.refusal = message;
        return this;
    }

    /** The exit checks that did not let the stage go, with the reason typed so far. */
    public StageRequest moved(Lifecycle.Moved m, String reason) {
        this.moved = m;
        this.overrideReason = reason;
        return this;
    }

    /** A part of the model the controller made itself: the work area's model, a typed text, a confirmation. */
    public StageRequest part(String name, Object value) {
        parts.put(name, value);
        return this;
    }
}
