package aisdlc.ui;

import aisdlc.core.Feature;
import aisdlc.engine.Engine;
import aisdlc.runner.StageRunner;
import aisdlc.ui.web.features.FeatureTargets;
import aisdlc.ui.web.stages.Times;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.servlet.HandlerMapping;

/**
 * Puts {@link ShellView} in every model of the UI's controllers as {@code shell}, for {@code layout.html}. The repo and
 * feature come from the URL's {@code {repo}} and {@code {feature}} variables (section 9.2's base path
 * {@code /r/{repo}/f/{feature}}), checked: an unknown repo ID or a bad feature name is left out.
 *
 * <p>Everything it reads is optional, so a screen's {@code @WebMvcTest} slice, which loads this advice but not the shell's
 * beans, still renders the layout. Spring's own error controller is outside {@code aisdlc.ui}, so error pages get
 * nothing from here.
 *
 * <p>It runs before every handler of {@code aisdlc.ui}, POSTs and event streams included (UI redesign plan, step 2). So
 * what reads state files, the feature header and "Needs you", is handed over as {@link ShellView.Once}: only a drawn
 * page that shows them reads them, once.
 */
@ControllerAdvice(basePackages = "aisdlc.ui")
public class LayoutAdvice {

    private final ObjectProvider<UiContext> context;
    private final ObjectProvider<RepoRegistry> repos;
    private final ObjectProvider<WaitingApprovals> approvals;
    private final ObjectProvider<EngineClient> engine;
    private final ObjectProvider<UiEngines> engines;
    private final ObjectProvider<FeatureTargets> targets;

    public LayoutAdvice(ObjectProvider<UiContext> context, ObjectProvider<RepoRegistry> repos,
                        ObjectProvider<WaitingApprovals> approvals, ObjectProvider<EngineClient> engine,
                        ObjectProvider<UiEngines> engines, ObjectProvider<FeatureTargets> targets) {
        this.context = context;
        this.repos = repos;
        this.approvals = approvals;
        this.engine = engine;
        this.engines = engines;
        this.targets = targets;
    }

    /** Stored times as a person reads them: {@code ${when.at(x)}} on every page (UI redesign plan, step 3). */
    @ModelAttribute("when")
    public Times when() {
        return Times.local();
    }

    @ModelAttribute("shell")
    public ShellView shell(HttpServletRequest request) {
        Map<?, ?> vars = (Map<?, ?>) request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        String repoId = vars == null ? null : asString(vars.get("repo"));
        String feature = vars == null ? null : asString(vars.get("feature"));
        String repoPath = null;
        RepoRegistry.Repo repo = null;
        RepoRegistry registry = repos.getIfAvailable();
        if (repoId != null && registry != null) {
            repo = registry.find(repoId).orElse(null);
            repoPath = repo == null ? null : repo.path();
        }
        if (repoPath == null) {
            repoId = null;
        }
        if (repoId == null || !Feature.isValid(feature)) {
            feature = null;
        }
        UiContext ctx = context.getIfAvailable();
        String sdk = ctx == null ? null : ctx.settings().sdk();
        EngineClient client = engine.getIfAvailable();
        EngineLine line = client == null ? EngineLine.notStarted(sdk) : client.status();
        if (line == null) {
            line = EngineLine.notStarted(sdk);
        }
        WaitingApprovals w = approvals.getIfAvailable();
        List<WaitingApprovals.Entry> waiting = w == null ? List.of() : w.list();
        String approvalRepo = null;
        String approvalFeature = null;
        if (!waiting.isEmpty() && waiting.get(0).repoId() != null
                && RepoRegistry.ID.matcher(waiting.get(0).repoId()).matches()
                && Feature.isValid(waiting.get(0).feature())) {
            approvalRepo = waiting.get(0).repoId();
            approvalFeature = waiting.get(0).feature();
        }
        String approvalHref = approvalRepo == null ? "/" : "/r/" + approvalRepo + "/f/" + approvalFeature + "/"; // its current stage asks
        String view = viewOf(request.getRequestURI(), repoId, feature);
        RepoRegistry.Repo shown = repoPath == null ? null : repo;
        String repoIdShown = repoId;
        String featureShown = feature;
        int approvalsWaiting = waiting.size();
        ShellView.Once<ShellDetails.FeatureHeader> header = new ShellView.Once<>(() -> featureShown == null
                ? ShellDetails.FeatureHeader.NONE
                : ShellDetails.header(engineOf(shown), "/r/" + repoIdShown + "/f/" + featureShown, featureShown));
        ShellView.Once<ShellDetails.NeedsYou> needs = new ShellView.Once<>(() -> ShellDetails.needsYou(approvalsWaiting,
                approvalHref, repoIdShown, engineOf(shown), runnerOf(shown)));
        return new ShellView(repoId, repoPath, feature, line, waiting.size(), approvalRepo, approvalFeature,
                ctx == null ? null : ctx.version(), view, header, needs);
    }

    /** The feature view a page belongs to, from its address: the PR panel, the usage page, or the workflow. */
    static String viewOf(String uri, String repoId, String feature) {
        if (uri == null || repoId == null || feature == null) {
            return ShellView.WORKFLOW;
        }
        String base = "/r/" + repoId + "/f/" + feature;
        int at = uri.indexOf(base);
        String rest = at < 0 ? "" : uri.substring(at + base.length());
        if (rest.equals("/audit") || rest.startsWith("/audit/")) {
            return ShellView.AUDIT;
        }
        if (rest.equals("/documents") || rest.startsWith("/documents/")) {
            return ShellView.DOCUMENTS;
        }
        if (rest.equals("/pr") || rest.startsWith("/pr/")) {
            return ShellView.PULL_REQUESTS;
        }
        if (rest.equals("/usage") || rest.startsWith("/usage/")) {
            return ShellView.USAGE;
        }
        return ShellView.WORKFLOW;
    }

    private Engine engineOf(RepoRegistry.Repo repo) {
        UiEngines e = engines.getIfAvailable();
        if (repo == null || e == null) {
            return null;
        }
        try {
            return e.forRepo(repo.root());
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private StageRunner runnerOf(RepoRegistry.Repo repo) {
        FeatureTargets t = targets.getIfAvailable();
        if (repo == null || t == null) {
            return null;
        }
        try {
            return t.runner(repo);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static String asString(Object o) {
        return o instanceof String s ? s : null;
    }
}
