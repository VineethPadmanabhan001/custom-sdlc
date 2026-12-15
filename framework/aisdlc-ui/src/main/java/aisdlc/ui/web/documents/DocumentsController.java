package aisdlc.ui.web.documents;

import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.TextFiles;
import aisdlc.engine.DocumentVersions;
import aisdlc.ui.NotFoundException;
import aisdlc.ui.web.evidence.Evidence;
import aisdlc.ui.web.features.FeatureTargets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * The Documents tab (UI redesign plan, step 7): {@code GET F/documents}, every document of the feature with one selected,
 * and {@code GET F/documents/{id}}, one document's text, read-only. An ID must be one of the feature's own list; its path
 * comes from that list. It reads only.
 */
@Controller
public class DocumentsController {

    private static final String BASE = "/r/{repo}/f/{feature}";
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,120}");
    /** The longest text a page shows. */
    static final int MAX_CHARS = 400_000;

    private final FeatureTargets targets;

    public DocumentsController(FeatureTargets targets) {
        this.targets = targets;
    }

    @GetMapping(BASE + "/documents")
    public String documents(@PathVariable("repo") String repoId, @PathVariable("feature") String feature,
                            @RequestParam(name = "doc", required = false) String doc, Model model) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        model.addAttribute("documents", DocumentsPage.of(t.engine(), repoId, t.engine().store().read(feature), doc));
        model.addAttribute("repoId", repoId);
        model.addAttribute("feature", feature);
        return "documents/page";
    }

    /**
     * <b>Compare versions</b> (step 8): the difference between two kept versions of the record or the plan, as git shows it.
     * Without numbers, the last two. The versions come from the feature's history, never from the address.
     */
    @GetMapping(BASE + "/documents/{id}/compare")
    public String compare(@PathVariable("repo") String repoId, @PathVariable("feature") String feature,
                          @PathVariable("id") String id, @RequestParam(name = "from", required = false) String from,
                          @RequestParam(name = "to", required = false) String to, Model model) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        FeatureState s = t.engine().store().read(feature);
        String document = "plan".equals(id) || "clarifications".equals(id) ? id + ".md" : null;
        List<DocumentVersions.Version> versions = document == null ? List.of() : DocumentVersions.of(s, document);
        if (versions.size() < 2) {
            throw new NotFoundException("no two versions of '" + id + "' in " + feature);
        }
        DocumentVersions.Version b = version(versions, to, versions.get(versions.size() - 1));
        DocumentVersions.Version a = version(versions, from, versions.get(Math.max(0, versions.indexOf(b) - 1)));
        Git.Result r = t.engine().git().exec("diff", "--no-color", "--no-ext-diff", "--no-textconv", "--end-of-options", a.blob(),
                b.blob());
        String diff = r.exitCode() == 0 ? r.out() : null;
        model.addAttribute("compare", new Compare(document, "/r/" + repoId + "/f/" + feature + "/documents", id, versions, a, b,
                diff == null ? List.of() : Evidence.DiffLine.of(diff).stream().filter(x -> !"file".equals(x.kind())).toList(),
                diff == null ? "One of the two versions is not in this clone of the repo any more." : diff.isBlank()
                        ? "The two versions are the same." : Evidence.DiffLine.note(diff)));
        model.addAttribute("repoId", repoId);
        model.addAttribute("feature", feature);
        return "documents/compare";
    }

    /** What the compare page shows. */
    public record Compare(String document, String base, String id, List<DocumentVersions.Version> versions,
                          DocumentVersions.Version from, DocumentVersions.Version to, List<Evidence.DiffLine> diff, String note) {
    }

    private static DocumentVersions.Version version(List<DocumentVersions.Version> versions, String n,
                                                    DocumentVersions.Version otherwise) {
        return versions.stream().filter(v -> String.valueOf(v.n()).equals(n)).findFirst().orElse(otherwise);
    }

    @GetMapping(BASE + "/documents/{id}")
    public String document(@PathVariable("repo") String repoId, @PathVariable("feature") String feature,
                           @PathVariable("id") String id, Model model) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        FeatureState s = t.engine().store().read(feature);
        DocumentsPage.Doc d = ID.matcher(id).matches() ? DocumentsPage.document(t.engine(), s, id) : null;
        if (d == null) {
            throw new NotFoundException("no document '" + id + "' in " + feature);
        }
        String text = TextFiles.read(d.file());
        List<Evidence.Fact> facts = new ArrayList<>();
        facts.add(new Evidence.Fact("Made in", d.madeIn(), false));
        facts.add(new Evidence.Fact("Written by", d.by(), false));
        facts.add(new Evidence.Fact("Fingerprint", d.hash(), true));
        String note = text.length() <= MAX_CHARS ? null : "The document is long: only its first " + MAX_CHARS
                + " characters are shown.";
        String base = "/r/" + repoId + "/f/" + feature;
        model.addAttribute("e", new Evidence(d.name(), d.state(), d.tone(), d.what() + ".", facts, note, List.of(Evidence.Block.text(
                "The text", note == null ? text : text.substring(0, MAX_CHARS))), List.of(), base + "/documents?doc=" + id,
                "Documents"));
        model.addAttribute("repoId", repoId);
        model.addAttribute("feature", feature);
        return "evidence/page";
    }
}
