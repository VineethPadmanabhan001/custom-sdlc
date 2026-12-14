package aisdlc.ui.web.inputs;

import aisdlc.core.AisdlcException;
import aisdlc.engine.GatherInputs;
import aisdlc.engine.HumanActions;
import aisdlc.ingest.InputService;
import aisdlc.runner.RunView;
import aisdlc.ui.web.features.FeatureTargets;
import aisdlc.ui.web.inputs.InputsPage.AddReport;
import aisdlc.ui.web.inputs.InputsPage.Draft;
import aisdlc.ui.web.questions.FeatureAccess;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.view.RedirectView;

/**
 * The Inputs screen (slice 2, 6.8; DD-26): {@code GET /r/{repo}/f/{feature}/inputs} lists the design, each extra source
 * and each note; its forms run the developer's stage 1 commands through {@link HumanActions}, the same services as
 * {@code aisdlc ingest}, {@code input add}, {@code input remove}, {@code note add} and {@code note withdraw}. The
 * controller writes no file.
 *
 * <table>
 *   <caption>The routes (all POSTs need {@code confirm=yes}; without it they answer with a confirmation page)</caption>
 *   <tr><td>{@code POST .../inputs/design}</td><td>{@code path}: {@link HumanActions#ingest}</td></tr>
 *   <tr><td>{@code POST .../inputs/add}</td><td>{@code path} (one per line), {@code kind}, {@code name}:
 *       {@link HumanActions#inputAdd}; answers 200 with the page and what was added and skipped</td></tr>
 *   <tr><td>{@code POST .../inputs/url}</td><td>{@code url}, {@code kind}: {@link HumanActions#inputAddUrl}</td></tr>
 *   <tr><td>{@code POST .../inputs/note}</td><td>{@code text}, as typed: {@link HumanActions#noteAdd}</td></tr>
 *   <tr><td>{@code POST .../inputs/remove}</td><td>{@code name}: {@link HumanActions#inputRemove}</td></tr>
 *   <tr><td>{@code POST .../inputs/withdraw}</td><td>{@code id}, {@code reason}: {@link HumanActions#noteWithdraw}</td></tr>
 * </table>
 *
 * <p>A path is one on this machine (T-27), never an upload; quotes around it are removed, and a relative path is read
 * from the repo's root. A POST that works redirects (303) to the page with {@code ?result=<code>}, except <b>Add</b>,
 * whose answer is the page with its report (as the Q&amp;A import's): what was skipped and why cannot go in an address.
 * A refusal is the page with status 422, its one-line message and the text that was typed. Every action is refused while
 * a step runs, as the timeline's human actions are (B-14).
 */
@Controller
public class InputsController {

    private static final String BASE = "/r/{repo}/f/{feature}/inputs";
    static final String PAGE = "inputs/index";
    static final String CONFIRM = "inputs/confirm";
    static final int REFUSED = 422;

    /** The result codes of this screen, each with its fixed sentence. */
    static final Map<String, String> RESULTS = Map.of(
            "design-ingested", "The design was ingested.",
            "url-added", "The page was fetched and added as a source.",
            "note-added", "The note was added.",
            "removed", "The source was removed. Questions that cite it are marked stale.",
            "withdrawn", "The note was withdrawn. Questions that cite it are marked stale.");

    private final FeatureTargets targets;

    public InputsController(FeatureTargets targets) {
        this.targets = targets;
    }

    // ---- the page ----

    @GetMapping(BASE)
    public ModelAndView page(@PathVariable("repo") String repoId, @PathVariable("feature") String feature,
                             @RequestParam(name = "result", required = false) String result) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        return show(t, FeatureAccess.sentence(RESULTS, result), null, null, null);
    }

    // ---- the forms ----

    /** The design's path (as the timeline's field): {@code ingest <docx>}. */
    @PostMapping(BASE + "/design")
    public ModelAndView design(@PathVariable("repo") String repoId, @PathVariable("feature") String feature,
                               @RequestParam(name = "path", required = false) String path,
                               @RequestParam(name = "confirm", required = false) String confirm) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        Draft draft = new Draft("design", path, null, null, null, null, null, null);
        Path docx;
        try {
            docx = InputPaths.resolve(t.root(), path);
        } catch (IllegalArgumentException e) {
            return refused(t, InputPaths.unquote(path).isEmpty() ? "give the path of the design (.docx) on this machine"
                    : e.getMessage(), draft);
        }
        if (!confirmed(confirm)) {
            return confirm(t, "design", "Ingest the design at " + docx + "? It replaces the design ingested before, if "
                    + "any.", null, fields("path", docx.toString()));
        }
        return act(t, draft, () -> {
            actions(t).ingest(feature, docx);
            return "design-ingested";
        });
    }

    /** <b>Add a file or folder</b>: {@code input add <file|folder>... --kind <k> [--name <n>]}. */
    @PostMapping(BASE + "/add")
    public ModelAndView add(@PathVariable("repo") String repoId, @PathVariable("feature") String feature,
                            @RequestParam(name = "path", required = false) String path,
                            @RequestParam(name = "kind", required = false) String kind,
                            @RequestParam(name = "name", required = false) String name,
                            @RequestParam(name = "confirm", required = false) String confirm) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        Draft draft = new Draft("add", path, kind, name, null, null, null, null);
        List<String> paths = InputPaths.lines(t.root(), path);
        if (paths.isEmpty()) {
            return refused(t, "give the path of a file or folder on this machine (one per line)", draft);
        }
        String k = kind(kind);
        if (k == null) {
            return refused(t, "choose the kind: functional, technical or both", draft);
        }
        String n = blankToNull(name);
        if (!confirmed(confirm)) {
            return confirm(t, "add", "Add " + (paths.size() == 1 ? paths.get(0) : paths.size() + " paths") + " as "
                    + k + " input" + (n == null ? "" : ", named " + n) + "? A folder gives its top-level files.",
                    paths.size() == 1 ? null : String.join("\n", paths),
                    fields("path", String.join("\n", paths), "kind", k, "name", n));
        }
        try {
            requireSettled(t);
            InputService.AddResult r = actions(t).inputAdd(feature, paths, k, n);
            String said = r.added().isEmpty() ? "Nothing was added: see why each path was skipped."
                    : "Added " + r.added().size() + " source(s)"
                    + (r.skipped().isEmpty() ? "." : "; " + r.skipped().size() + " path(s) skipped.");
            return show(t, said, null, null, AddReport.of(r));
        } catch (AisdlcException e) {
            return refusal(t, e, draft);
        } catch (IllegalArgumentException e) {
            return refused(t, e.getMessage(), draft);
        }
    }

    /** <b>Add a URL</b>: {@code input add <url> --kind <k>}; only a page on the documentation allow list is fetched. */
    @PostMapping(BASE + "/url")
    public ModelAndView url(@PathVariable("repo") String repoId, @PathVariable("feature") String feature,
                            @RequestParam(name = "url", required = false) String url,
                            @RequestParam(name = "kind", required = false) String kind,
                            @RequestParam(name = "confirm", required = false) String confirm) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        Draft draft = new Draft("url", null, kind, null, url, null, null, null);
        String u = url == null ? "" : url.strip();
        if (!GatherInputs.isUrl(u)) {
            return refused(t, "give the page's address, starting with https://", draft);
        }
        String k = kind(kind);
        if (k == null) {
            return refused(t, "choose the kind: functional, technical or both", draft);
        }
        if (!confirmed(confirm)) {
            return confirm(t, "url", "Fetch " + u + " and add it as " + k + " input? Only a page on the documentation "
                    + "allow list is fetched.", null, fields("url", u, "kind", k));
        }
        return act(t, draft, () -> {
            actions(t).inputAddUrl(feature, u, k, null);
            return "url-added";
        });
    }

    /** <b>Add a note</b>: the words go to the jar as typed (D-061), with the source "developer, in the UI". */
    @PostMapping(BASE + "/note")
    public ModelAndView note(@PathVariable("repo") String repoId, @PathVariable("feature") String feature,
                             @RequestParam(name = "text", required = false) String text,
                             @RequestParam(name = "confirm", required = false) String confirm) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        Draft draft = new Draft("note", null, null, null, null, text, null, null);
        if (text == null || text.isBlank()) {
            return refused(t, "the note is empty", draft);
        }
        if (!confirmed(confirm)) {
            return confirm(t, "note", "Add this note? A note is never edited: a wrong one is withdrawn, and a new one "
                    + "replaces it.", text, fields("text", text));
        }
        return act(t, draft, () -> {
            actions(t).noteAdd(feature, text);
            return "note-added";
        });
    }

    /** <b>Remove</b> a source: {@code input remove <name>}. */
    @PostMapping(BASE + "/remove")
    public ModelAndView remove(@PathVariable("repo") String repoId, @PathVariable("feature") String feature,
                               @RequestParam(name = "name", required = false) String name,
                               @RequestParam(name = "confirm", required = false) String confirm) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        Draft draft = new Draft("remove", null, null, null, null, null, name, null);
        String n = blankToNull(name);
        if (n == null) {
            return refused(t, "name the source to remove", draft);
        }
        if (!confirmed(confirm)) {
            return confirm(t, "remove", "Remove the source " + n + "? Its files go, and the questions that cite it are "
                    + "marked stale.", null, fields("name", n));
        }
        return act(t, draft, () -> {
            actions(t).inputRemove(feature, n);
            return "removed";
        });
    }

    /** <b>Withdraw</b> a note, with a reason: {@code note withdraw <DN-id> --reason <why>}. */
    @PostMapping(BASE + "/withdraw")
    public ModelAndView withdraw(@PathVariable("repo") String repoId, @PathVariable("feature") String feature,
                                 @RequestParam(name = "id", required = false) String id,
                                 @RequestParam(name = "reason", required = false) String reason,
                                 @RequestParam(name = "confirm", required = false) String confirm) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        String i = blankToNull(id);
        Draft draft = new Draft("withdraw", null, null, null, null, null, i == null ? "" : i, reason);
        if (i == null) {
            return refused(t, "name the note to withdraw", draft);
        }
        String why = blankToNull(reason);
        if (why == null) {
            return refused(t, "withdrawing a note needs a reason", draft);
        }
        if (!confirmed(confirm)) {
            return confirm(t, "withdraw", "Withdraw note " + i + "? It stays in notes.md, marked withdrawn with your "
                    + "reason, and the questions that cite it are marked stale.", null,
                    fields("id", i, "reason", why));
        }
        return act(t, draft, () -> {
            actions(t).noteWithdraw(feature, i, why);
            return "withdrawn";
        });
    }

    // ---- helpers ----

    @FunctionalInterface
    private interface Work {
        /** Does the work; returns the result code. */
        String run();
    }

    /** Runs an action once the run is settled; redirects (303) with its result code, or shows the refusal. */
    private ModelAndView act(FeatureTargets.Target t, Draft draft, Work work) {
        String code;
        try {
            requireSettled(t);
            code = work.run();
        } catch (AisdlcException e) {
            return refusal(t, e, draft);
        } catch (IllegalArgumentException e) {
            return refused(t, e.getMessage(), draft);
        }
        RedirectView view = new RedirectView("/r/" + t.repoId() + "/f/" + t.feature() + "/inputs?result=" + code,
                false, false, false);
        view.setStatusCode(HttpStatus.SEE_OTHER);
        return new ModelAndView(view);
    }

    /** The jar's refusal: the page with 422. An internal error (exit 4) is not a refusal and goes to the error page. */
    private ModelAndView refusal(FeatureTargets.Target t, AisdlcException e, Draft draft) {
        if (e.exitCode() == AisdlcException.INTERNAL) {
            throw e;
        }
        return refused(t, e.getMessage(), draft);
    }

    private ModelAndView refused(FeatureTargets.Target t, String message, Draft draft) {
        ModelAndView mav = show(t, null, FeatureAccess.oneLine(message), draft, null);
        mav.setStatus(HttpStatusCode.valueOf(REFUSED));
        return mav;
    }

    private ModelAndView show(FeatureTargets.Target t, String resultText, String error, Draft draft, AddReport report) {
        ModelAndView mav = new ModelAndView(PAGE);
        mav.addObject("page", InputsPage.build(t.repoId(), t.feature(), t.engine(), !view(t).settled(), resultText, error,
                draft, report));
        return mav;
    }

    /** The confirmation page of a form posted without JavaScript: the same fields again, with {@code confirm=yes}. */
    private static ModelAndView confirm(FeatureTargets.Target t, String action, String question, String preview,
                                        Map<String, String> fields) {
        ModelAndView mav = new ModelAndView(CONFIRM);
        mav.addObject("repoId", t.repoId());
        mav.addObject("feature", t.feature());
        mav.addObject("action", action);
        mav.addObject("question", question);
        mav.addObject("preview", preview);
        List<String[]> hidden = new ArrayList<>();
        fields.forEach((k, v) -> {
            if (v != null) {
                hidden.add(new String[] {k, v});
            }
        });
        mav.addObject("fields", hidden);
        return mav;
    }

    private static Map<String, String> fields(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    private RunView view(FeatureTargets.Target t) {
        return targets.runner(t).view(t.feature());
    }

    /** As every human action of the timeline: refused while a step runs (B-14). */
    private void requireSettled(FeatureTargets.Target t) {
        if (!view(t).settled()) {
            throw AisdlcException.refused("a step of " + t.feature() + " is running; wait for it to settle, or stop it");
        }
    }

    private HumanActions actions(FeatureTargets.Target t) {
        return targets.actions(t);
    }

    private static boolean confirmed(String confirm) {
        return "yes".equals(confirm);
    }

    /** The kind, or null when it is not one of the three. */
    private static String kind(String kind) {
        String k = kind == null || kind.isBlank() ? InputService.DEFAULT_KIND : kind.strip().toLowerCase(Locale.ROOT);
        return InputService.KINDS.contains(k) ? k : null;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
