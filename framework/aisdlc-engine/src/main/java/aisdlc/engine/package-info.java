/**
 * Module aisdlc-engine: the step engine (DD-19), the stages, the lifecycle and the engine's commands.
 *
 * <h2>Structure (slice 1b, spec section 8.2)</h2>
 * <ul>
 *   <li>{@link aisdlc.engine.StepEngine} is a dispatcher. For {@code step} it handles an open step and expired leases,
 *       then runs the {@link aisdlc.engine.StepInterceptor}s of the {@link aisdlc.engine.StepRegistry} in section 8.3's
 *       order, then the {@link aisdlc.engine.StageHandler} of the feature's stage (after its
 *       {@link aisdlc.engine.StageHandler#prepare} hook). {@code step --after} hands the report to the step's owner
 *       ({@link aisdlc.engine.StepOwner}), then decides the next answer.</li>
 *   <li>Handlers and interceptors answer only through the {@link aisdlc.engine.StepContext}: {@code done},
 *       {@code human}, {@code stop} end the driver run; {@code agent}, {@code askQuestion}, {@code askChoice} open a step
 *       with a token, a lease and the guard file, owned by the caller.</li>
 *   <li>Work that counts attempts goes through the {@link aisdlc.engine.AttemptLoop} (section 8.5), whose owner
 *       implements {@link aisdlc.engine.AttemptOwner}; the loop calls the {@link aisdlc.engine.CheckRunner} for the
 *       precheck.</li>
 *   <li>{@link aisdlc.engine.Lifecycle} moves between stages ({@code state advance|skip}), per phase for stages 8 to
 *       10, and completes a feature at stage 13, after the retro at stage 12 (slice 2, O-114).</li>
 * </ul>
 *
 * <h2>Who builds what</h2>
 * WP17 holds the structure and stages 0 to 5 ({@code StartStage} ... {@code ClarifyStage}), the interceptors
 * {@code MechanicalStep} and {@code PendingChecks}, and the stubs. The later packages replace their stub files, keeping
 * each class name and its public constructor taking the {@link aisdlc.engine.Engine}:
 * <ul>
 *   <li>WP18: {@code PlanStage}, {@code ClarifyPatches}, {@code DocumentLocks}, {@code ReviseRuns},
 *       {@code LateAnswers}, {@code RaisedQuestions};</li>
 *   <li>WP19: {@code BuildStage}, {@code PrecheckCheckRunner};</li>
 *   <li>WP20: {@code ReviewStage};</li>
 *   <li>WP21: {@code PlanPrStage}, {@code PhasePrStage}, {@code FinishStage}, {@code FixPath}; the PR steps they share
 *       ({@link aisdlc.engine.PrSteps}, also behind {@code pr open}).</li>
 * </ul>
 * No stage is a stub since WP21; {@link aisdlc.engine.StubStage} stays for later slices.
 */
package aisdlc.engine;
