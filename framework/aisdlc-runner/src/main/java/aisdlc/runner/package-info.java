/**
 * The stage runner (DD-19; slice 1c, sections 6, 7, 10 and 11; WP31, WP32): it carries out the step engine's answers
 * in-process, with SDK sessions for {@code agent} answers. Headless, so the UI and the evals share it. It depends on the
 * engine interface only; adapters are found at run time.
 *
 * <ul>
 *   <li>{@link aisdlc.runner.StageRunner}: one per repo, with one runner thread; {@link aisdlc.runner.RunView} is what
 *       it shows, {@link aisdlc.runner.RunEvents} what it tells.</li>
 *   <li>{@link aisdlc.runner.AskBroker}: who answers an {@code ask} (the UI waits for the developer; the evals answer).</li>
 *   <li>{@link aisdlc.runner.PermissionPolicy} over a {@link aisdlc.runner.PermissionBroker}: the guards, then a choice
 *       made for this run, then the developer (7.2, 7.3).</li>
 *   <li>{@link aisdlc.runner.GuardToolGate}: the guards as a Java callback (7.1).</li>
 *   <li>{@link aisdlc.runner.SessionSpecs}: every session option (5.4); {@link aisdlc.runner.RunnerSettings}: the
 *       machine's settings.</li>
 *   <li>{@link aisdlc.runner.UsageRecorder}: {@code .aisdlc/local/usage/<feature>.jsonl} (section 11).</li>
 * </ul>
 *
 * No step token ever leaves {@code StageRunner}'s memory: not in a view, an event, a log line or a file.
 */
package aisdlc.runner;
