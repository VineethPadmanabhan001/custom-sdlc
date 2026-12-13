package aisdlc.ui.web.progress;

import aisdlc.core.ProcessRunner;
import aisdlc.engine.HumanActions;
import aisdlc.runner.StageRunner;
import org.springframework.stereotype.Component;

/**
 * The jar commands the progress screen runs for the developer (6.7): {@code precheck --force} and
 * {@code task done --by-hand}. It makes the {@link HumanActions} of a repo on the registry of that repo's stage runner
 * (its exit checks, check runner and owners), with the system's Maven. A test replaces this bean to run a fake Maven.
 */
@Component
public class ProgressActions {

    /** The actions of the repo whose runner this is. */
    public HumanActions forRepo(StageRunner runner) {
        return new HumanActions(runner.registry(), ProcessRunner.system());
    }
}
