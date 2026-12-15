package aisdlc.ui.web.stages;

import aisdlc.ui.web.features.FeatureTargets;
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
 * The stage pages (UI redesign plan, step 3): {@code GET /r/{repo}/f/{feature}/} is the current stage,
 * {@code .../stages/{n}} any stage of the feature's workflow, with {@code ?phase=P2} on stages 8 to 10. It reads only; each
 * button posts to the controller that has always done its work.
 */
@Controller
public class StageController {

    private static final String BASE = "/r/{repo}/f/{feature}";

    private final FeatureTargets targets;
    private final StagePages pages;

    public StageController(FeatureTargets targets, StagePages pages) {
        this.targets = targets;
        this.pages = pages;
    }

    @GetMapping({BASE, BASE + "/"})
    public String now(@PathVariable("repo") String repoId, @PathVariable("feature") String feature,
                      @RequestParam(name = "result", required = false) String result, Model model) {
        return pages.show(StageRequest.current(targets.require(repoId, feature)).result(result), model);
    }

    @GetMapping(BASE + "/stages/{stage}")
    public String stage(@PathVariable("repo") String repoId, @PathVariable("feature") String feature,
                        @PathVariable("stage") int stage, @RequestParam(name = "phase", required = false) String phase,
                        @RequestParam(name = "track", required = false) String track,
                        @RequestParam(name = "result", required = false) String result, Model model) {
        return pages.show(StageRequest.of(targets.require(repoId, feature), stage).phase(phase).track(track).result(result),
                model);
    }

    /** <b>Export the measures</b> (stage 11): the JSON of {@code aisdlc report --measures --export}, as a download. */
    @GetMapping(BASE + "/measures.json")
    public ResponseEntity<byte[]> measures(@PathVariable("repo") String repoId, @PathVariable("feature") String feature) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        byte[] body = MeasuresPage.measures(t.engine()).toJson(feature).getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("measures-" + feature + ".json").build().toString())
                .contentLength(body.length).body(body);
    }
}
