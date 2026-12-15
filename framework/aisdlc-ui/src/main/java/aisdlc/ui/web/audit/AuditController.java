package aisdlc.ui.web.audit;

import aisdlc.ui.web.features.FeatureTargets;
import aisdlc.ui.web.stages.Times;
import aisdlc.ui.web.trail.Trails;
import java.nio.charset.StandardCharsets;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * The Audit trail tab (UI redesign plan, step 6): {@code GET F/audit}, everything that happened on the feature, and
 * {@code GET F/audit/export}, the same list as a Markdown file. The filters are in the address, so they work without
 * JavaScript. It reads only.
 */
@Controller
public class AuditController {

    private static final String BASE = "/r/{repo}/f/{feature}";

    private final FeatureTargets targets;

    public AuditController(FeatureTargets targets) {
        this.targets = targets;
    }

    @GetMapping(BASE + "/audit")
    public String audit(@PathVariable("repo") String repoId, @PathVariable("feature") String feature,
                        @RequestParam(name = "who", required = false) String who,
                        @RequestParam(name = "show", required = false) String show,
                        @RequestParam(name = "stage", required = false) String stage,
                        @RequestParam(name = "all", required = false) String all, Model model) {
        model.addAttribute("audit", page(targets.require(repoId, feature), who, show, stage, all));
        model.addAttribute("repoId", repoId);
        model.addAttribute("feature", feature);
        return "audit/page";
    }

    @GetMapping(BASE + "/audit/export")
    public ResponseEntity<byte[]> export(@PathVariable("repo") String repoId, @PathVariable("feature") String feature,
                                         @RequestParam(name = "who", required = false) String who,
                                         @RequestParam(name = "show", required = false) String show,
                                         @RequestParam(name = "stage", required = false) String stage,
                                         @RequestParam(name = "all", required = false) String all) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        byte[] body = page(t, who, show, stage, all).markdown(feature, Times.local(), t.engine().clock().iso())
                .getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok().contentType(new MediaType("text", "markdown", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("audit-trail-" + feature + ".md").build().toString())
                .contentLength(body.length).body(body);
    }

    private static AuditPage page(FeatureTargets.Target t, String who, String show, String stage, String all) {
        return AuditPage.of("/r/" + t.repoId() + "/f/" + t.feature(), Trails.of(t.engine(), t.repoId(), t.feature()), who, show,
                stage, all);
    }
}
