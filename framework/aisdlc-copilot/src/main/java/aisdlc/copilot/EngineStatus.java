package aisdlc.copilot;

/**
 * What a started engine reports, for the UI's status bar and {@code doctor --probe} check 9 (section 5.3).
 *
 * @param sdk           {@code legacy} or {@code current}: the adapter in use ({@code ui.sdk})
 * @param engineVersion the engine's version, from the SDK's {@code getStatus()}
 * @param protocol      the protocol version the engine speaks
 * @param authenticated true when the CLI is signed in
 * @param authType      how it is signed in ({@code user}, ...), or null
 */
public record EngineStatus(String sdk, String engineVersion, int protocol, boolean authenticated, String authType) {
}
