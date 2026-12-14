package aisdlc.runner;

import aisdlc.copilot.PermissionAsk;
import aisdlc.copilot.PermissionReply;
import java.util.concurrent.CompletionStage;

/**
 * Who decides a permission request that reaches the developer (section 7.2, step 4). {@link PermissionPolicy} calls it
 * only after the guards found nothing to refuse and no choice made for this run allowed the request.
 *
 * <ul>
 *   <li><b>The UI</b> (WP34's {@code ScreenPermissionBroker}) keeps the request, registers its future with
 *       {@code WaitingApprovals.add(ask.requestId(), repoId, feature, future, PermissionReply.userNotAvailable())}, and
 *       returns the future <b>incomplete</b>. The developer's click completes it: <b>Allow once</b> with
 *       {@link PermissionReply#allowOnce()}; <b>Allow for the rest of this run</b> with
 *       {@code offer.allowForRun(scope.key())}, whose reply is {@code ALLOW_ONCE}; <b>Deny</b> with
 *       {@link PermissionReply#reject(String)} and the reason the agent will see. Nothing is approved automatically and
 *       there is no timeout (O-66).</li>
 *   <li><b>The evals</b> (WP38's {@code EvalPermissionBroker}, O-82) answer at once from the CLI eval's allow list.</li>
 * </ul>
 *
 * <p><b>It never blocks:</b> it runs on an engine thread (section 1). A broker that throws, returns null, or whose stage
 * fails or completes with null, gives {@code REJECT}: the policy fails closed.
 */
public interface PermissionBroker {

    /**
     * Decides one request.
     *
     * @param feature the feature whose run asks
     * @param ask     the request, as the engine gave it
     * @param offer   what <b>Allow for the rest of this run</b> may cover for this request (section 7.3); none for
     *                {@code url}, {@code mcp} and other kinds
     * @return the reply, completed now or later; never approve-for-the-session
     */
    CompletionStage<PermissionReply> decide(String feature, PermissionAsk ask, PermissionOffer offer);

    /**
     * The feature's driver run ended ({@code human}, {@code stop}, {@code done}, an abandon, or the step was closed from a
     * terminal). The policy has dropped the run's choices and rejected its requests still waiting; a broker drops what it
     * keeps for the run (its banner entries complete with the policy's rejection). Called on the runner thread.
     */
    default void runEnded(String feature) {
    }

    /**
     * The feature's agent turn ended, in any way (idle, stop, timeout, error, a stopped engine), and its session is
     * closed (m11). The policy has rejected that feature's requests still waiting: nobody can act on them any more. A
     * broker drops what it keeps for them (its banner entries complete with a rejection), so a late click changes
     * nothing. The run's choices stay. Called on the runner thread.
     */
    default void turnEnded(String feature) {
    }
}
