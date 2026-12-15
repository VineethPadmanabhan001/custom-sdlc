package aisdlc.ui.web.stages;

import aisdlc.ui.web.features.FeatureTargets;
import jakarta.servlet.http.HttpServletRequest;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.view.RedirectView;

/**
 * The addresses the screens had before the stage pages (UI redesign plan, step 3b): each sends the browser to the stage
 * that shows its work now, with the same query, so a bookmark or a printed link keeps working.
 */
public final class OldAddresses {

    /** What a query of the UI's own pages holds; anything else is dropped, so nothing from outside goes into a header. */
    private static final Pattern QUERY = Pattern.compile("[A-Za-z0-9=&_.-]{1,200}");

    private OldAddresses() {
    }

    /** A redirect to a stage's page, for a phase when one is given. */
    public static ModelAndView to(FeatureTargets.Target t, int stage, String phase, HttpServletRequest request) {
        String query = request == null ? null : request.getQueryString();
        String kept = query != null && QUERY.matcher(query).matches() ? query : null;
        String own = phase == null ? null : "phase=" + phase;
        String all = own == null ? kept : kept == null ? own : own + "&" + kept;
        RedirectView view = new RedirectView("/r/" + t.repoId() + "/f/" + t.feature() + "/stages/" + stage
                + (all == null ? "" : "?" + all), false, false, false);
        view.setStatusCode(HttpStatus.FOUND);
        return new ModelAndView(view);
    }
}
