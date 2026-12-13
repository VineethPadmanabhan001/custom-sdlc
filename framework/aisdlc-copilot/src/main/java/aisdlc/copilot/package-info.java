/**
 * The Copilot engine as the UI, the runner and the evals see it (slice 1c, section 5.1; WP29): one interface, the
 * locator, the child environment and the factory that picks an adapter by {@code ui.sdk}. No SDK class is used here.
 *
 * <ul>
 *   <li>{@link aisdlc.copilot.CopilotEngine} and {@link aisdlc.copilot.AgentSession}: start the runtime, open or resume
 *       a session, send a prompt and wait for the end of the turn.</li>
 *   <li>{@link aisdlc.copilot.SessionSpec}: every option of a session, with the two callbacks:
 *       {@link aisdlc.copilot.ToolGate} (the guards) and {@link aisdlc.copilot.PermissionGate} (the developer).</li>
 *   <li>{@link aisdlc.copilot.EngineListener}: the session's events, in the session-log shape
 *       ({@link aisdlc.copilot.EngineEvents}).</li>
 *   <li>{@link aisdlc.copilot.EngineLocator}, {@link aisdlc.copilot.ChildEnvironment},
 *       {@link aisdlc.copilot.EngineFactory}: find the CLI, build the child's environment, make the adapter.</li>
 * </ul>
 *
 * The test-jar holds {@code FakeCopilotEngine} (section 13.1) and {@code CopilotEngineContract}, the shared test each
 * adapter's tests extend.
 */
package aisdlc.copilot;
