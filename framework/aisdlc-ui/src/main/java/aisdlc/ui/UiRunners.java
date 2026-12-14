package aisdlc.ui;

import aisdlc.runner.AskBroker;
import aisdlc.runner.RunnerSettings;
import aisdlc.runner.SessionSpecs;
import aisdlc.runner.StageRunner;
import aisdlc.ui.web.approvals.ScreenPermissionBroker;
import aisdlc.ui.web.live.ScreenRunEvents;
import aisdlc.watch.SessionFinder;
import jakarta.annotation.PreDestroy;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Each repo's {@link StageRunner} (section 6.1; B-10): one per repo, built on first use through
 * {@link UiEngines#perRepo}, so each repo has one runner thread. Every runner shares the process's one engine
 * ({@link UiCopilot}), the screens' ask broker (every ask waits), and gets its own permission broker and events, which
 * know the repo.
 *
 * <p>Controllers call {@link #forRepoId} with the URL's repo ID and then the runner's methods ({@code start},
 * {@code answered}, {@code choose}, {@code next}, {@code view}, {@code activity}, ...). The runner writes files only
 * through the jar's classes.
 */
@Component
public final class UiRunners {

    private static final Logger LOG = LoggerFactory.getLogger(UiRunners.class);

    private final UiContext context;
    private final UiEngines engines;
    private final RepoRegistry repos;
    private final UiCopilot copilot;
    private final ScreenPermissionBroker permissions;
    private final AskBroker asks;
    private final ScreenRunEvents events;
    private final List<StageRunner> made = new CopyOnWriteArrayList<>();

    public UiRunners(UiContext context, UiEngines engines, RepoRegistry repos, UiCopilot copilot,
                     ScreenPermissionBroker permissions, ScreenAskBroker asks, ScreenRunEvents events) {
        this.context = context;
        this.engines = engines;
        this.repos = repos;
        this.copilot = copilot;
        this.permissions = permissions;
        this.asks = asks;
        this.events = events;
    }

    /** The runner of the repo with this URL ID; {@link NotFoundException} (404) for an unknown ID. */
    public StageRunner forRepoId(String repoId) {
        return forRepo(repos.require(repoId).root());
    }

    /** The runner of the repo at {@code root}, built on first use. */
    public StageRunner forRepo(Path root) {
        String repoId = RepoRegistry.idOf(root);
        return engines.perRepo(root, StageRunner.class, engine -> {
            StageRunner runner = new StageRunner(engine, copilot, permissions.forRepo(repoId), asks,
                    events.forRepo(repoId), settings());
            made.add(runner);
            return runner;
        });
    }

    /**
     * The runner settings of section 4, from the {@code ui.*} keys and {@code install.json}'s plugin folders; none with
     * {@code ui.runtime.pluginFolders: none}, so the sessions rely on the installed plugin (O-59, M8).
     */
    public RunnerSettings settings() {
        UiSettings s = context.settings();
        Path copilotHome = SessionFinder.copilotHome(null, null, System::getenv);
        return RunnerSettings.of(s.agentStepTimeoutMinutes(), s.disabledMcpServers(), s.activityItems(),
                s.activityOutputLines(), SessionSpecs.pluginFolders(context.home(), s.pluginFolders()))
                .withCopilotHome(copilotHome);
    }

    /** Stops every runner's threads; open agent steps stay open for <b>Resume</b> (6.4). */
    @PreDestroy
    public void close() {
        for (StageRunner r : made) {
            try {
                r.close();
            } catch (RuntimeException e) {
                LOG.warn("a runner did not close cleanly: {}", e.getMessage());
            }
        }
        made.clear();
    }
}
