package aisdlc.ui.web.usage;

import aisdlc.core.Feature;
import aisdlc.engine.Engine;
import aisdlc.runner.UsageRecorder;
import aisdlc.ui.NotFoundException;
import aisdlc.ui.RepoRegistry;
import aisdlc.ui.UiEngines;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.servlet.ModelAndView;

/**
 * The usage page (slice 1c, section 9.10; D-044): {@code GET /r/{repo}/f/{feature}/usage}. Per stage and per agent step:
 * the agent, the model, the five token counts, the cost Copilot reports and the time taken, from
 * {@code .aisdlc/local/usage/<feature>.jsonl} (section 11); totals per stage and per feature; and, best effort (O-79),
 * the totals of the repo's terminal sessions from the CLI's own session log. It writes nothing.
 */
@Controller
public class UsageController {

    private final RepoRegistry repos;
    private final UiEngines engines;
    private final TerminalUsage terminal;

    public UsageController(RepoRegistry repos, UiEngines engines, TerminalUsage terminal) {
        this.repos = repos;
        this.engines = engines;
        this.terminal = terminal;
    }

    @GetMapping("/r/{repo}/f/{feature}/usage")
    public ModelAndView usage(@PathVariable String repo, @PathVariable String feature) {
        RepoRegistry.Repo r = repos.require(repo);
        if (!Feature.isValid(feature)) {
            throw new NotFoundException("no feature '" + feature + "'");
        }
        Engine engine = engines.forRepo(r.root());
        if (!engine.store().exists(feature)) {
            throw new NotFoundException("no feature '" + feature + "' in repo " + repo);
        }
        ModelAndView mav = new ModelAndView("usage/page");
        mav.addObject("repoId", repo);
        mav.addObject("feature", feature);
        mav.addObject("table", UsageTable.of(new UsageRecorder(engine.paths()).read(feature)));
        mav.addObject("briefs", BriefSizes.of(engine.store().read(feature)));
        mav.addObject("terminal", terminal.find(r.root(), engine.paths()));
        return mav;
    }
}
