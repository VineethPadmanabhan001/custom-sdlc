package aisdlc.ui.web.pr;

import aisdlc.core.ProcessRunner;
import aisdlc.engine.Engine;
import aisdlc.engine.HumanActions;
import aisdlc.vcs.AdoStub;
import aisdlc.vcs.PrService;
import org.springframework.stereotype.Component;

/**
 * The jar commands the PR panel runs for the developer (6.7): {@code pr record}, {@code pr merged}, {@code restack}
 * (through {@link HumanActions}) and {@code pr status}, as {@code aisdlc pr status} runs it (it fetches, through git, as
 * the command does). A test replaces this bean to run fakes.
 */
@Component
public class PrActions {

    /** The human-only actions of the repo of {@code engine}. */
    public HumanActions human(Engine engine) {
        return new HumanActions(engine);
    }

    /** {@code pr status}: finds merged PRs from the {@code Merged PR <n>:} commits, and flags completions into phase branches. */
    public PrService.StatusReport status(Engine engine, String feature) {
        AdoStub stub = AdoStub.forFeature(engine.root(), ProcessRunner.system(), engine.config(), feature);
        return new PrService(engine.store(), stub, engine.git()).status(feature);
    }
}
