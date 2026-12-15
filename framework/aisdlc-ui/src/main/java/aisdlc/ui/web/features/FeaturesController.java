package aisdlc.ui.web.features;

import aisdlc.core.AisdlcException;
import aisdlc.core.Feature;
import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import aisdlc.engine.Engine;
import aisdlc.engine.Links;
import aisdlc.engine.StartService;
import aisdlc.engine.Stages;
import aisdlc.ui.RepoRegistry;
import aisdlc.ui.UiContext;
import aisdlc.ui.UiEngines;
import aisdlc.ui.WaitingApprovals;
import aisdlc.ui.web.timeline.TimelineModel;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * The features list (section 9.3; WP34): {@code GET /} and the start form {@code POST /r/{repo}/features}.
 *
 * <ul>
 *   <li><b>Repos</b> (O-74): the launch repo and those of {@code repos.json}, by path; IDs only in URLs.</li>
 *   <li><b>Per feature</b>: name, mode, stage, the open run (front end, since, lease end), waiting approvals, last change.
 *       Read from the state only: nothing is written to show the list.</li>
 *   <li><b>Start</b>: {@code StartService} in-process, on the repo's engine, which names the stable {@code aisdlc.jar}
 *       of {@code install.json} (O-75). Without it, Start is refused with "run {@code aisdlc setup}". Quick mode needs
 *       the one-line description and "Does this change the API?" (1b 8.10).</li>
 * </ul>
 *
 * A start redirects to {@code /?result=started}; a refusal shows the list again with status 422 and the message.
 */
@Controller
public class FeaturesController {

    private static final Logger LOG = LoggerFactory.getLogger(FeaturesController.class);
    /** The status of a refused form (section 9.2: the same page, with the one-line message). */
    public static final int REFUSED = 422;
    /** The longest one-line description accepted. */
    static final int MAX_DESCRIPTION = 500;

    private final RepoRegistry repos;
    private final UiEngines engines;
    private final WaitingApprovals approvals;
    private final UiContext context;

    public FeaturesController(RepoRegistry repos, UiEngines engines, WaitingApprovals approvals, UiContext context) {
        this.repos = repos;
        this.engines = engines;
        this.approvals = approvals;
        this.context = context;
    }

    /**
     * One feature of a repo, as the list shows it. {@code link} (slice 2, DD-30): a linked feature's line, "linked to
     * &lt;home feature&gt; in &lt;home repo&gt;", from its own state; null for a feature that is not linked.
     */
    public record FeatureRow(String name, String mode, int stage, String stageName, String phase, boolean complete,
                             String runFrontEnd, String runSince, String runLeaseUntil, boolean runExpired,
                             int waitingApprovals, String lastChange, String problem, String link) {

        public boolean hasRun() {
            return runFrontEnd != null;
        }
    }

    /** One repo with its features. */
    public record RepoRow(String id, String path, boolean launch, List<FeatureRow> features) {
    }

    /** The start form's values, kept when a start is refused. */
    public record StartForm(String repo, String name, String mode, String description, String apiChange) {

        static StartForm empty() {
            return new StartForm(null, "", FeatureState.MODE_FULL, "", "");
        }
    }

    @GetMapping("/")
    public String list(@RequestParam(name = "result", required = false) String result, Model model) {
        model.addAttribute("result", result);
        return page(model, StartForm.empty(), null);
    }

    /**
     * <b>Start a feature</b> (9.3): {@code name}, {@code mode} ({@code full}, {@code understand}, {@code quick}); for quick,
     * {@code description} (one line) and {@code apiChange} ({@code yes} or {@code no}).
     */
    @PostMapping("/r/{repo}/features")
    public String start(@PathVariable("repo") String repoId,
                        @RequestParam(name = "name", required = false) String name,
                        @RequestParam(name = "mode", required = false) String mode,
                        @RequestParam(name = "description", required = false) String description,
                        @RequestParam(name = "apiChange", required = false) String apiChange,
                        Model model, HttpServletResponse response) {
        RepoRegistry.Repo repo = repos.require(repoId);
        StartForm form = new StartForm(repoId, nz(name).strip(), nz(mode).strip().toLowerCase(Locale.ROOT),
                nz(description), nz(apiChange).strip().toLowerCase(Locale.ROOT));
        try {
            start(repo.root(), form);
        } catch (AisdlcException | IllegalArgumentException e) {
            response.setStatus(REFUSED);
            return page(model, form, oneLine(e.getMessage()));
        }
        return "redirect:/?result=started";
    }

    private void start(Path root, StartForm form) {
        engines.requireStableJar(); // O-75: refused with "run `aisdlc setup`" without install.json
        Feature.require(form.name());
        String mode = form.mode().isEmpty() ? FeatureState.MODE_FULL : form.mode();
        Engine engine = engines.forRepo(root);
        StartService service = new StartService(engine);
        if (!FeatureState.MODE_QUICK.equals(mode)) {
            if (!FeatureState.MODE_FULL.equals(mode) && !FeatureState.MODE_UNDERSTAND.equals(mode)) {
                throw AisdlcException.usage("mode must be full, understand or quick, not '" + form.mode() + "'");
            }
            service.start(form.name(), mode);
            return;
        }
        String text = form.description().strip();
        if (text.isEmpty()) {
            throw AisdlcException.usage("quick mode needs a one-line description of the change");
        }
        if (text.contains("\n") || text.contains("\r") || text.length() > MAX_DESCRIPTION) {
            throw AisdlcException.usage("the description must be one line of at most " + MAX_DESCRIPTION + " characters");
        }
        if (!"yes".equals(form.apiChange()) && !"no".equals(form.apiChange())) {
            throw AisdlcException.usage("answer \"Does this change the API?\" with yes or no");
        }
        if (engine.store().exists(form.name())) {
            throw AisdlcException.refused("feature '" + form.name() + "' is already started");
        }
        // StartService reads quick mode's description from a file inside the feature folder, where the start skill
        // writes it (1b 8.10); the UI writes the same file through the jar's TextFiles, then starts.
        Path file = engine.paths().featureDir(form.name()).resolve(StartService.QUICK_DESCRIPTION_FILE);
        boolean made = !Files.exists(file);
        TextFiles.write(file, text + "\n");
        try {
            service.start(form.name(), FeatureState.MODE_QUICK, file, form.apiChange());
        } catch (RuntimeException e) {
            if (made) {
                removeQuietly(file);
            }
            throw e;
        }
    }

    private String page(Model model, StartForm form, String refusal) {
        List<RepoRow> rows = new ArrayList<>();
        for (RepoRegistry.Repo r : repos.repos()) {
            rows.add(new RepoRow(r.id(), r.path(), r.launch(), features(r)));
        }
        model.addAttribute("repos", rows);
        model.addAttribute("form", form);
        model.addAttribute("refusal", refusal);
        model.addAttribute("installed", engines.stableJar() != null);
        if (!model.containsAttribute("result")) {
            model.addAttribute("result", null);
        }
        return "features/list";
    }

    private List<FeatureRow> features(RepoRegistry.Repo repo) {
        Engine engine = engines.forRepo(repo.root());
        List<FeatureRow> out = new ArrayList<>();
        List<String> names;
        try {
            names = engine.store().list();
        } catch (RuntimeException e) {
            return out;
        }
        for (String f : names) {
            int waiting = approvals.list(repo.id(), f).size();
            try {
                FeatureState s = engine.store().read(f);
                boolean complete = Engine.isComplete(s);
                String phase = Stages.isPhaseStage(s.stage) && s.phase > 0 ? "P" + s.phase : null;
                FeatureState.Run run = s.run;
                out.add(new FeatureRow(f, s.mode, s.stage, complete ? "complete" : TimelineModel.stageName(s.stage),
                        phase, complete, run == null ? null : run.frontEnd, run == null ? null : run.startedAt,
                        run == null ? null : run.leaseUntil,
                        run != null && context.clock().isExpired(run.leaseUntil), waiting, s.updatedAt, null,
                        Links.linkLine(s)));
            } catch (RuntimeException e) {
                out.add(new FeatureRow(f, null, -1, null, null, false, null, null, null, false, waiting, null,
                        "its state cannot be read: " + oneLine(e.getMessage()), null));
            }
        }
        return out;
    }

    private static void removeQuietly(Path file) {
        try {
            Files.deleteIfExists(file);
            Path dir = file.getParent();
            try (var s = Files.list(dir)) {
                if (s.findAny().isEmpty()) {
                    Files.deleteIfExists(dir);
                }
            }
        } catch (IOException | RuntimeException e) {
            LOG.debug("the quick description file of a refused start was left: {}", e.getMessage());
        }
    }

    /** A refusal as the page shows it: its first line, at most 400 characters. */
    public static String oneLine(String s) {
        if (s == null || s.isBlank()) {
            return "the request was refused";
        }
        String line = s.strip().lines().findFirst().orElse("").strip();
        return line.length() <= 400 ? line : line.substring(0, 397) + "...";
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
