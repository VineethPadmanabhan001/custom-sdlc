package aisdlc.ui.web.features;

import aisdlc.core.AisdlcException;
import aisdlc.core.Feature;
import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import aisdlc.engine.Cleanup;
import aisdlc.engine.Engine;
import aisdlc.engine.HumanActions;
import aisdlc.engine.Links;
import aisdlc.engine.StartService;
import aisdlc.engine.Stages;
import aisdlc.ui.RepoRegistry;
import aisdlc.ui.ShellDetails;
import aisdlc.ui.UiEngines;
import aisdlc.ui.WaitingApprovals;
import aisdlc.ui.web.stages.StagePages;
import aisdlc.ui.web.stages.StageTexts;
import aisdlc.ui.web.stages.StageTurn;
import aisdlc.ui.web.stages.Times;
import aisdlc.ui.web.trail.Trail;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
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
 *   <li><b>Per feature</b>: its workflow, where it is, what it needs from the developer (the words of its stage page), and
 *       what happened last. Nothing is written to show the list.</li>
 *   <li><b>Start</b>: {@code StartService} in-process, on the repo's engine, which names the stable {@code aisdlc.jar}
 *       of {@code install.json} (O-75). Without it, Start is refused with "run {@code aisdlc setup}". Quick mode needs
 *       the one-line description and "Does this change the API?" (1b 8.10).</li>
 * </ul>
 *
 * A start goes to the new feature's first stage; a refusal shows the list again with status 422 and the message.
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
    private final StagePages pages;

    public FeaturesController(RepoRegistry repos, UiEngines engines, WaitingApprovals approvals, StagePages pages) {
        this.repos = repos;
        this.engines = engines;
        this.approvals = approvals;
        this.pages = pages;
    }

    /**
     * One feature of a repo, as the list shows it (UI redesign plan, step 10).
     *
     * @param line     what it is: a quick change's description, or when it was started
     * @param link     for a linked feature (slice 2, DD-30), its home feature and repo; else null
     * @param workflow the workflow's name
     * @param where    {@code Stage 4 of 12: Questions}, or {@code Complete}
     * @param bar      the state of each stage of its workflow, in order: done, current, not-reached
     * @param needs    what it needs from the developer, in a few words
     * @param yours    true when the next move is the developer's
     * @param href     where that is done
     * @param last     what happened last, or null
     * @param lastAt   when
     * @param problem  why its state cannot be read, or null
     */
    public record FeatureRow(String name, String line, String link, String workflow, String where, List<String> bar, String needs,
                             boolean yours, String href, String last, String lastAt, String problem) {
    }

    /** One repo with its features, and what the cleanup would remove (null when nothing; D-089). */
    public record RepoRow(String id, String path, boolean launch, List<FeatureRow> features, CleanupRow cleanup) {
    }

    /** The scratch files aisdlc left in a repo (D-089): how many, their size, one line per kind, and what is skipped. */
    public record CleanupRow(int files, String size, List<String> lines, List<String> notes) {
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
        return "redirect:/r/" + repoId + "/f/" + form.name() + "/?result=created";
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

    /**
     * <b>Clean up</b> (D-089; the user, 2026-12-26: no hanging files at the end of a session): {@code aisdlc cleanup} for
     * every feature of the repo, through {@link HumanActions#cleanup}. The card above the button lists what goes; the
     * record, the branches and the clones stay. A feature with an open step is skipped, and said.
     */
    @PostMapping("/r/{repo}/cleanup")
    public String cleanup(@PathVariable("repo") String repoId, Model model, HttpServletResponse response) {
        RepoRegistry.Repo repo = repos.require(repoId);
        try {
            Cleanup.Result r = new HumanActions(engines.forRepo(repo.root())).cleanup(null);
            model.addAttribute("cleaned", r.text());
        } catch (AisdlcException | IllegalArgumentException e) {
            response.setStatus(REFUSED);
            return page(model, StartForm.empty(), oneLine(e.getMessage()));
        }
        return page(model, StartForm.empty(), null);
    }

    /** What the cleanup would remove in the repo, or null when nothing (nothing is written). */
    private CleanupRow cleanup(RepoRegistry.Repo repo) {
        try {
            Cleanup.Plan p = new Cleanup(engines.forRepo(repo.root())).planAll();
            return p.isEmpty() ? null : new CleanupRow(p.items().size(), Cleanup.size(p.bytes()), p.lines(), p.notes());
        } catch (RuntimeException e) {
            return null;
        }
    }

    private String page(Model model, StartForm form, String refusal) {
        List<RepoRow> rows = new ArrayList<>();
        for (RepoRegistry.Repo r : repos.repos()) {
            rows.add(new RepoRow(r.id(), r.path(), r.launch(), features(r), cleanup(r)));
        }
        model.addAttribute("repos", rows);
        model.addAttribute("form", form);
        model.addAttribute("refusal", refusal);
        model.addAttribute("installed", engines.stableJar() != null);
        model.addAttribute("none", rows.stream().allMatch(r -> r.features().isEmpty()));
        if (!model.containsAttribute("result")) {
            model.addAttribute("result", null);
        }
        if (!model.containsAttribute("cleaned")) {
            model.addAttribute("cleaned", null);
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
            try {
                out.add(row(repo, engine, f));
            } catch (RuntimeException e) {
                out.add(new FeatureRow(f, null, null, null, null, List.of(), null, false, null, null, null,
                        "Its state cannot be read: " + oneLine(e.getMessage())));
            }
        }
        // what waits for the developer first, what is complete last; else by name
        out.sort(Comparator.comparingInt((FeatureRow r) -> r.yours() ? 0 : "Complete".equals(r.where()) ? 2 : 1));
        return out;
    }

    private FeatureRow row(RepoRegistry.Repo repo, Engine engine, String f) {
        FeatureState s = engine.store().read(f);
        boolean complete = Engine.isComplete(s);
        String base = "/r/" + repo.id() + "/f/" + f;
        List<ShellDetails.StageItem> stages = ShellDetails.stages(s, base, null).stream()
                .filter(x -> !"skipped".equals(x.state())).toList();
        ShellDetails.StageItem now = stages.stream().filter(ShellDetails.StageItem::current).findFirst().orElse(null);
        int last = FeatureState.MODE_UNDERSTAND.equals(s.mode) ? Stages.LAST_UNDERSTAND : Stages.LAST;
        String where = complete ? "Complete" : now == null ? "Not started" : "Stage " + now.stage()
                + (FeatureState.MODE_QUICK.equals(s.mode) ? "" : " of " + last) + ": " + now.name()
                + (now.phase() == null || s.phases.size() < 2 ? "" : ", phase " + now.phase().substring(1));

        int waiting = approvals.list(repo.id(), f).size();
        String needs;
        boolean yours = true;
        if (waiting > 0) {
            needs = waiting == 1 ? "Approve a request" : "Approve " + waiting + " requests";
        } else if (complete) {
            needs = "Nothing";
            yours = false;
        } else {
            StageTurn turn = pages.turn(new FeatureTargets.Target(repo, f, engine), s);
            yours = turn.yours();
            needs = (yours ? "" : "Nothing. ") + turn.ask().replaceFirst("\\.$", "");
        }
        Trail.Entry e = null;
        for (Trail.Entry x : Trail.of(base, s, List.of(), List.of(), List.of(), List.of())) { // the history is enough here
            e = x.minor() ? e : x;
        }
        String line = s.quick != null && s.quick.description != null && !s.quick.description.isBlank()
                ? s.quick.description.strip() : "Started " + Times.local().day(s.createdAt);
        return new FeatureRow(f, line, Links.linkLine(s), StageTexts.modeName(s.mode), where,
                stages.stream().map(ShellDetails.StageItem::state).toList(), needs, yours, base + "/",
                e == null ? null : (e.who() == Trail.Who.YOU ? e.actor() + ": " : "") + e.text().replaceFirst("\\.$", ""),
                e == null ? s.updatedAt : e.at(), null);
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
