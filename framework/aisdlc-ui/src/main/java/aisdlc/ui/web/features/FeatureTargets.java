package aisdlc.ui.web.features;

import aisdlc.core.Feature;
import aisdlc.core.ProcessRunner;
import aisdlc.engine.Engine;
import aisdlc.engine.HumanActions;
import aisdlc.engine.StepEngine;
import aisdlc.runner.StageRunner;
import aisdlc.ui.NotFoundException;
import aisdlc.ui.RepoRegistry;
import aisdlc.ui.UiEngines;
import aisdlc.ui.UiRunners;
import java.nio.file.Path;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * The repo and feature a screen's URL names ({@code /r/{repo}/f/{feature}}, section 9.2), checked: an unknown repo ID,
 * a bad feature name or a feature with no state is a 404. Also gives the repo's runner and its {@link HumanActions}.
 *
 * <p>{@link HumanActions} is kept per repo in {@link UiEngines#perRepo}, over the runner's own registry, so a button
 * records what its CLI command records with the same exit checks the runner uses; Maven runs through the system's
 * processes. Tests put their own (with a fake Maven) in that slot before the first use.
 */
@Component
public final class FeatureTargets {

    /** A repo's feature that a URL names. */
    public record Target(RepoRegistry.Repo repo, String feature, Engine engine) {

        public String repoId() {
            return repo.id();
        }

        public Path root() {
            return repo.root();
        }
    }

    private final RepoRegistry repos;
    private final UiEngines engines;
    private final UiRunners runners;

    public FeatureTargets(RepoRegistry repos, UiEngines engines, UiRunners runners) {
        this.repos = repos;
        this.engines = engines;
        this.runners = runners;
    }

    /** The repo with this URL ID; 404 when the UI does not show it. */
    public RepoRegistry.Repo repo(String repoId) {
        return repos.require(repoId);
    }

    /** The repo at this path, when the UI shows it. */
    public Optional<RepoRegistry.Repo> shows(Path root) {
        return root == null ? Optional.empty() : repos.find(RepoRegistry.idOf(root));
    }

    /** The feature; 404 when the repo is not shown, the name is not a feature name, or the feature has no state. */
    public Target require(String repoId, String feature) {
        RepoRegistry.Repo r = repos.require(repoId);
        if (!Feature.isValid(feature)) {
            throw new NotFoundException("not a feature name: " + feature);
        }
        Engine e = engines.forRepo(r.root());
        if (!e.store().exists(feature)) {
            throw new NotFoundException("no feature " + feature + " in repo " + repoId);
        }
        return new Target(r, feature, e);
    }

    /** The repo's runner (one per repo, 6.1). */
    public StageRunner runner(Target t) {
        return runners.forRepo(t.root());
    }

    /** The repo's runner, by repo. */
    public StageRunner runner(RepoRegistry.Repo r) {
        return runners.forRepo(r.root());
    }

    /** The buttons that run jar commands (6.7), over the repo's runner's registry. */
    public HumanActions actions(Target t) {
        StageRunner runner = runner(t);
        return engines.perRepo(t.root(), HumanActions.class,
                e -> new HumanActions(runner.registry(), ProcessRunner.system()));
    }

    /**
     * The step engine over the repo's runner's registry (slice 2, 10.5): the Retro screen's <b>Run again</b> calls
     * {@code StepEngine.retro} on it, as {@code aisdlc retro} does, and an agent answer is then run by the runner. Kept per
     * repo in {@link UiEngines#perRepo}; tests put their own in that slot.
     */
    public StepEngine steps(Target t) {
        StageRunner runner = runner(t);
        return engines.perRepo(t.root(), StepEngine.class,
                e -> new StepEngine(runner.registry().engine(), runner.registry()));
    }
}
