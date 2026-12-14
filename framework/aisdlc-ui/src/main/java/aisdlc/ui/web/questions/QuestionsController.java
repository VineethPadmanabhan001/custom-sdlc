package aisdlc.ui.web.questions;

import aisdlc.core.AisdlcException;
import aisdlc.engine.HumanActions;
import aisdlc.questions.QuestionService;
import aisdlc.runner.RunView;
import aisdlc.runner.StageRunner;
import aisdlc.ui.RepoRegistry;
import aisdlc.ui.UiEngines;
import aisdlc.ui.UiRunners;
import aisdlc.ui.web.questions.QuestionsPage.Draft;
import aisdlc.ui.web.questions.QuestionsPage.ImportReport;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;

/**
 * The grilling Q&amp;A screen (DD-5, DD-6; section 9.6): the developer's open questions, the questions for a BA, an API
 * designer or a tech lead (slice 2) with export and import, and the answers. Each question shows its track; the address's
 * {@code track} ({@code functional} or {@code technical}) shows one track only (slice 2, 6.8). Every change goes through {@link QuestionService} (or
 * {@link HumanActions} for the import), which write {@code questions.json} and {@code questions.md}; the controller
 * writes no file.
 *
 * <p>Each POST redirects to the page with a fixed result code ({@code ?result=answered}); a refusal renders the same page
 * with status 422 and the refusal's one-line message, and the text that was typed stays in its form. Export answers with
 * the file; import answers with the page and its per-list report (status 200).
 *
 * <p>When the question just answered is the {@code ask} the run waits for, the controller calls
 * {@link StageRunner#answered}, which reports it with {@code after} and carries the run on. No other answer touches the
 * runner.
 */
@Controller
public class QuestionsController {

    static final String PAGE = "questions/index";

    /** The result codes of this screen, each with its fixed sentence. */
    static final Map<String, String> RESULTS = Map.of(
            "answered", "Your answer is recorded.",
            "accepted", "The recommended answer is recorded as your assumption.",
            "recorded", "The answer you entered for someone else is recorded.");

    /** An imported file may be at most 1 MB (9.6). */
    public static final long MAX_UPLOAD_BYTES = 1024 * 1024;

    static final int UNPROCESSABLE = 422;

    private final RepoRegistry repos;
    private final UiEngines engines;
    private final UiRunners runners;

    public QuestionsController(RepoRegistry repos, UiEngines engines, UiRunners runners) {
        this.repos = repos;
        this.engines = engines;
        this.runners = runners;
    }

    @GetMapping("/r/{repo}/f/{feature}/questions")
    public String page(@PathVariable String repo, @PathVariable String feature,
                       @RequestParam(name = "result", required = false) String result,
                       @RequestParam(name = "track", required = false) String track, Model model) {
        FeatureAccess.Target t = FeatureAccess.resolve(repos, engines, repo, feature);
        model.addAttribute("page", QuestionsPage.build(t, view(t), result, null, null, null, QuestionsPage.track(track)));
        return PAGE;
    }

    /** The developer's own answer, as typed, with the UI as its source (O-76). */
    @PostMapping("/r/{repo}/f/{feature}/questions/{qid}/answer")
    public String answer(@PathVariable String repo, @PathVariable String feature, @PathVariable String qid,
                         @RequestParam(name = "text", required = false) String text,
                         @RequestParam(name = "vsAssumption", required = false) String vsAssumption,
                         Model model, HttpServletResponse response) {
        FeatureAccess.Target t = FeatureAccess.resolve(repos, engines, repo, feature);
        Draft draft = new Draft(qid, text, null, vsAssumption);
        return record(t, qid, "answered", draft, model, response, service -> service.answer(qid, text,
                FeatureAccess.blankToNull(vsAssumption), aisdlc.questions.Answer.UI));
    }

    /** Accepts the recommended answer: it is recorded and the question's status becomes {@code assumption}. */
    @PostMapping("/r/{repo}/f/{feature}/questions/{qid}/accept")
    public String accept(@PathVariable String repo, @PathVariable String feature, @PathVariable String qid,
                         Model model, HttpServletResponse response) {
        FeatureAccess.Target t = FeatureAccess.resolve(repos, engines, repo, feature);
        return record(t, qid, "accepted", null, model, response, service -> service.acceptRecommended(qid, aisdlc.questions.Answer.UI));
    }

    /** An answer a BA, an API designer or a tech lead gave, entered for them: it needs their name (DD-5). */
    @PostMapping("/r/{repo}/f/{feature}/questions/{qid}/answer-for")
    public String answerFor(@PathVariable String repo, @PathVariable String feature, @PathVariable String qid,
                            @RequestParam(name = "text", required = false) String text,
                            @RequestParam(name = "by", required = false) String by,
                            @RequestParam(name = "vsAssumption", required = false) String vsAssumption,
                            Model model, HttpServletResponse response) {
        FeatureAccess.Target t = FeatureAccess.resolve(repos, engines, repo, feature);
        Draft draft = new Draft(qid, text, by, vsAssumption);
        return record(t, qid, "recorded", draft, model, response, service -> service.answerFor(qid, text, by,
                FeatureAccess.blankToNull(vsAssumption)));
    }

    /**
     * Export: the open questions for a BA, an API designer or a tech lead as {@code questions-<feature>.md}, as a
     * download. Their
     * {@code exportedAt} is set, as {@code aisdlc questions export} does.
     */
    @PostMapping("/r/{repo}/f/{feature}/questions/export")
    public Object export(@PathVariable String repo, @PathVariable String feature, Model model,
                         HttpServletResponse response) {
        FeatureAccess.Target t = FeatureAccess.resolve(repos, engines, repo, feature);
        QuestionService.Exported exported;
        try {
            exported = t.engine().questions(feature).export();
        } catch (AisdlcException e) {
            return refuse(t, model, response, e, null, null);
        }
        if (exported.ids().isEmpty()) {
            return refuse(t, model, response, AisdlcException.usage(
                    "There is no open question for a BA, an API designer or a tech lead to export."), null, null);
        }
        byte[] body = exported.markdown().getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "markdown", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("questions-" + feature + ".md").build().toString())
                .contentLength(body.length)
                .body(body);
    }

    /**
     * Import: the returned file (at most 1 MB) through {@link HumanActions#questionsImport}. The page answers with what
     * each list got. An unknown question ID refuses the whole file and records nothing.
     */
    @PostMapping(path = "/r/{repo}/f/{feature}/questions/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public String importFile(@PathVariable String repo, @PathVariable String feature,
                             @RequestParam(name = "file", required = false) MultipartFile file, Model model,
                             HttpServletResponse response) {
        FeatureAccess.Target t = FeatureAccess.resolve(repos, engines, repo, feature);
        try {
            String markdown = read(file);
            QuestionService.Imported done = new HumanActions(t.engine()).questionsImport(feature, markdown);
            model.addAttribute("page", QuestionsPage.build(t, view(t), null, null, null, ImportReport.of(done)));
            return QuestionsController.PAGE;
        } catch (AisdlcException e) {
            return refuse(t, model, response, e, null, null);
        }
    }

    // ---- helpers ----

    private String record(FeatureAccess.Target t, String qid, String code, Draft draft, Model model,
                          HttpServletResponse response, java.util.function.Consumer<QuestionService> change) {
        try {
            change.accept(t.engine().questions(t.feature()));
        } catch (AisdlcException e) {
            return refuse(t, model, response, e, draft, null);
        }
        try {
            carryOn(t, qid);
        } catch (AisdlcException e) {
            return refuse(t, model, response, AisdlcException.refused("The answer is recorded, but the run could not carry "
                    + "on: " + e.getMessage()), null, null);
        }
        return FeatureAccess.redirect(t, "/questions", code);
    }

    /** Tells the runner when the question answered is the open ask. Any other question leaves the runner alone. */
    private void carryOn(FeatureAccess.Target t, String qid) {
        StageRunner runner = runners.forRepoId(t.repoId());
        RunView view = runner == null ? null : runner.view(t.feature());
        if (qid.equals(QuestionsPage.openQuestionAsk(view))) {
            runner.answered(t.feature(), view.stepId());
        }
    }

    private RunView view(FeatureAccess.Target t) {
        StageRunner runner = runners.forRepoId(t.repoId());
        return runner == null ? null : runner.view(t.feature());
    }

    /** The same page with status 422 and the refusal's one-line message. */
    private String refuse(FeatureAccess.Target t, Model model, HttpServletResponse response, AisdlcException e,
                          Draft draft, ImportReport report) {
        response.setStatus(UNPROCESSABLE);
        model.addAttribute("page", QuestionsPage.build(t, view(t), null, FeatureAccess.oneLine(e.getMessage()), draft,
                report));
        return PAGE;
    }

    /** The upload as text: at most 1 MB of UTF-8 (a leading byte order mark is dropped). */
    static String read(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw AisdlcException.usage("Choose the returned questions file to import.");
        }
        if (file.getSize() > MAX_UPLOAD_BYTES) {
            throw AisdlcException.usage("The file is larger than 1 MB; an answers file is smaller.");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw AisdlcException.usage("The file could not be read.");
        }
        try {
            String text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
            return text.startsWith("﻿") ? text.substring(1) : text;
        } catch (CharacterCodingException e) {
            throw AisdlcException.usage("The file is not UTF-8 text.");
        }
    }
}
