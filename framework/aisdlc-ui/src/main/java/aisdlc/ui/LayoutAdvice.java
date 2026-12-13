package aisdlc.ui;

import aisdlc.core.Feature;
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
 */
@ControllerAdvice(basePackages = "aisdlc.ui")
public class LayoutAdvice {

    private final ObjectProvider<UiContext> context;
    private final ObjectProvider<RepoRegistry> repos;
    private final ObjectProvider<WaitingApprovals> approvals;
    private final ObjectProvider<EngineClient> engine;

    public LayoutAdvice(ObjectProvider<UiContext> context, ObjectProvider<RepoRegistry> repos,
                        ObjectProvider<WaitingApprovals> approvals, ObjectProvider<EngineClient> engine) {
        this.context = context;
        this.repos = repos;
        this.approvals = approvals;
        this.engine = engine;
    }

    @ModelAttribute("shell")
    public ShellView shell(HttpServletRequest request) {
        Map<?, ?> vars = (Map<?, ?>) request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        String repoId = vars == null ? null : asString(vars.get("repo"));
        String feature = vars == null ? null : asString(vars.get("feature"));
        String repoPath = null;
        RepoRegistry registry = repos.getIfAvailable();
        if (repoId != null && registry != null) {
            repoPath = registry.find(repoId).map(RepoRegistry.Repo::path).orElse(null);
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
        return new ShellView(repoId, repoPath, feature, line, waiting.size(), approvalRepo, approvalFeature,
                ctx == null ? null : ctx.version());
    }

    private static String asString(Object o) {
        return o instanceof String s ? s : null;
    }
}
