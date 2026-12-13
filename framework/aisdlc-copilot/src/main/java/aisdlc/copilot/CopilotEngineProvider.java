package aisdlc.copilot;

/**
 * Makes the engine of one SDK. Each adapter module registers one in
 * {@code META-INF/services/aisdlc.copilot.CopilotEngineProvider}; {@link EngineFactory} finds them with
 * {@link java.util.ServiceLoader}, so the runner and the UI's code depend on no adapter (section 2). The test-jar's fake
 * engine has no provider: no setting can select it (O-90).
 *
 * <p>A provider has a public no-argument constructor and is cheap to make; {@link #create} starts nothing.
 */
public interface CopilotEngineProvider {

    /** {@code ui.sdk} for {@code com.github:copilot-sdk-java} 1.0.34 ({@code LegacySdkEngine}, D-057). */
    String LEGACY = "legacy";
    /** {@code ui.sdk} for {@code com.microsoft:copilot-sdk} 2.0.12 ({@code CurrentSdkEngine}, O-57). */
    String CURRENT = "current";

    /** The {@code ui.sdk} value this provider answers to: {@link #LEGACY} or {@link #CURRENT}. */
    String sdk();

    /**
     * A new engine for the connection. Starts nothing (the engine starts on {@link CopilotEngine#start()}).
     *
     * @throws EngineException {@code MIRROR_NEEDS_CURRENT} when the SDK cannot use a {@code mirror} connection
     */
    CopilotEngine create(EngineConnection connection);
}
