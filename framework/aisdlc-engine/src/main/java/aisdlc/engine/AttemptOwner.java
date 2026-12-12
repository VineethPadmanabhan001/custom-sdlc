package aisdlc.engine;

/**
 * A step owner whose work counts attempts through the {@link AttemptLoop}: {@code BuildStage} (tasks),
 * {@code ReviewStage} (review fixes), {@code FixPath} (phase fixes). The loop owns the attempt steps themselves (the
 * agent steps and the {@code files} and {@code tests} asks); it asks the work's owner for the {@link AttemptLoop.WorkSpec}
 * again whenever it needs one, also in a later process (a pending check resumed by the next {@code step}).
 */
public interface AttemptOwner extends StepOwner {

    /**
     * The spec of a work item this owner started, by work ID. Called by the loop on every report, choice, abandon and
     * pending check. Must give the same spec for the same work while it is open.
     */
    AttemptLoop.WorkSpec workSpec(StepContext ctx, String workId);
}
