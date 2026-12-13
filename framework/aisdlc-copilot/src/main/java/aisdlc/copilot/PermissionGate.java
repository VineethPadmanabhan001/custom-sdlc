package aisdlc.copilot;

import java.util.concurrent.CompletionStage;

/**
 * Answers the engine's permission requests (section 7.2; WP32's {@code PermissionPolicy} over a
 * {@code PermissionBroker}). The adapter registers it as the session's permission handler.
 *
 * <p><b>It never blocks.</b> It returns at once, often with an incomplete stage that the developer's click completes
 * (section 1). There is no timeout (O-66). Nothing is approved automatically, and never for the whole session.
 *
 * <p><b>It fails closed.</b> When it throws, returns null, or its stage completes exceptionally or with null, the adapter
 * rejects the request.
 */
@FunctionalInterface
public interface PermissionGate {

    CompletionStage<PermissionReply> ask(PermissionAsk ask);
}
