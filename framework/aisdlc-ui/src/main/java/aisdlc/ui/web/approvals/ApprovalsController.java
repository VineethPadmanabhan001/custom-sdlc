package aisdlc.ui.web.approvals;

import aisdlc.core.Feature;
import aisdlc.ui.NotFoundException;
import aisdlc.ui.RepoRegistry;
import aisdlc.ui.web.features.FeaturesController;
import aisdlc.ui.web.live.LiveController;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Approvals (sections 7.2, 7.3, 9.2; WP34): {@code POST /approvals/{requestId}} with {@code decision} one of
 * {@code once}, {@code run} or {@code deny}.
 *
 * <ul>
 *   <li>{@code once}: <b>Allow once</b>.</li>
 *   <li>{@code run}, with {@code scope} the key of one of the offered scopes: <b>Allow for the rest of this run</b>
 *       ({@code offer.allowForRun(scope)}); a later request it covers is allowed without the screen.</li>
 *   <li>{@code deny}, with {@code reason}: <b>Deny</b>; the agent sees the reason (or "denied by the developer").</li>
 * </ul>
 *
 * Then it redirects to the feature's live panel with {@code ?result=allowed}, {@code allowed-for-run} or {@code denied}.
 * A request that no longer waits (answered, or its run ended), a bad decision or a scope not offered shows the panel
 * again with status 422; the forms carry {@code repo} and {@code feature} for that. Nothing is written: choices live in
 * the runner's memory only.
 */
@Controller
public class ApprovalsController {

    private final ScreenPermissionBroker broker;
    private final RepoRegistry repos;
    private final LiveController live;

    public ApprovalsController(ScreenPermissionBroker broker, RepoRegistry repos, LiveController live) {
        this.broker = broker;
        this.repos = repos;
        this.live = live;
    }

    @PostMapping("/approvals/{requestId}")
    public String answer(@PathVariable("requestId") String requestId,
                         @RequestParam(name = "decision", required = false) String decision,
                         @RequestParam(name = "scope", required = false) String scope,
                         @RequestParam(name = "reason", required = false) String reason,
                         @RequestParam(name = "repo", required = false) String formRepo,
                         @RequestParam(name = "feature", required = false) String formFeature,
                         Model model, HttpServletResponse response) {
        ScreenPermissionBroker.Pending p = broker.find(requestId).orElse(null);
        String repoId = p != null ? p.repoId() : formRepo;
        String feature = p != null ? p.feature() : formFeature;
        ScreenPermissionBroker.Decision d = ScreenPermissionBroker.Decision.parse(decision);
        if (d == null) {
            return refused(repoId, feature, "choose Allow once, Allow for the rest of this run, or Deny", model,
                    response);
        }
        ScreenPermissionBroker.Outcome outcome;
        try {
            outcome = broker.answer(requestId, d, scope, reason);
        } catch (IllegalArgumentException e) {
            return refused(repoId, feature, e.getMessage(), model, response);
        }
        if (outcome == ScreenPermissionBroker.Outcome.GONE) {
            return refused(repoId, feature, "this request no longer waits: it was answered, or its run ended", model,
                    response);
        }
        String code = switch (outcome) {
            case ALLOWED_ONCE -> "allowed";
            case ALLOWED_FOR_RUN -> "allowed-for-run";
            default -> "denied";
        };
        return "redirect:/r/" + p.repoId() + "/f/" + p.feature() + "/live?result=" + code;
    }

    private String refused(String repoId, String feature, String message, Model model, HttpServletResponse response) {
        if (repoId == null || !RepoRegistry.ID.matcher(repoId).matches() || repos.find(repoId).isEmpty()
                || !Feature.isValid(feature)) {
            throw new NotFoundException("no waiting request, and no feature to show");
        }
        String view = live.render(repoId, feature, false, message, model);
        response.setStatus(FeaturesController.REFUSED);
        return view;
    }
}
