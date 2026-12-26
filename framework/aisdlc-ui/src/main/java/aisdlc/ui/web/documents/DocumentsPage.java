package aisdlc.ui.web.documents;

import aisdlc.core.FeatureState;
import aisdlc.core.Ids;
import aisdlc.core.Paths;
import aisdlc.engine.DocumentVersions;
import aisdlc.engine.Engine;
import aisdlc.engine.GatherInputs;
import aisdlc.engine.ReviewFindings;
import aisdlc.engine.Stages;
import aisdlc.ingest.InputModel;
import aisdlc.questions.Question;
import aisdlc.questions.QuestionRules;
import aisdlc.runner.ApprovalLog;
import aisdlc.ui.web.stages.FindingsPage;
import aisdlc.ui.web.stages.StageFacts;
import aisdlc.ui.web.stages.StageTexts;
import aisdlc.ui.web.trail.Trail;
import aisdlc.ui.web.trail.Trails;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * The Documents tab (UI redesign plan, step 7): every document of a feature, the stage that made it, who wrote it and its
 * state; the working records kept on this machine; and one selected document with its history. Each document has a fixed ID
 * ({@code plan}, {@code p1-report}); its path comes from {@link Paths}, never from an address. Reads only.
 *
 * @param base     the feature's address
 * @param docs     the documents that are committed with the feature
 * @param local    the records on this machine only
 * @param selected the document beside the list, or null when there is none yet
 */
public record DocumentsPage(String base, List<Doc> docs, List<Local> local, Selected selected) {

    /**
     * One document.
     *
     * @param id    its ID in an address
     * @param name  its path below the feature's folder
     * @param what  what it is
     * @param stage the stage that makes it
     * @param phase the phase, or null
     * @param by    who wrote it
     * @param state its state in a word or two
     * @param tone  the state's colour: ok, warn, brand or empty
     * @param hash  its fingerprint, short, or null while it is not there
     * @param file  its file, or null while it is not there
     */
    public record Doc(String id, String name, String what, int stage, String phase, String by, String state, String tone,
                      String hash, Path file) {

        public boolean there() {
            return file != null;
        }

        /** {@code 6 Plan}, {@code 9 Code review}. */
        public String madeIn() {
            return stage + " " + StageTexts.name(stage);
        }
    }

    /** A kind of working record: how many there are, and where one is opened, or null. */
    public record Local(String name, String what, long entries, String href, String open) {
    }

    /**
     * The selected document.
     *
     * @param text    what it is for, and what its state means
     * @param open    where it is read
     * @param history what happened to it, oldest first
     * @param usedBy  the stages that read it, or null
     * @param compare where its versions are compared, or null when there are not two
     */
    public record Selected(Doc doc, String text, String open, List<Trail.Entry> history, String usedBy, String compare) {
    }

    /** Where the last two versions of a document are compared, or null when there are not two. */
    public static String compare(FeatureState s, String base, String id) {
        return DocumentVersions.of(s, id + ".md").size() < 2 ? null : base + "/documents/" + id + "/compare";
    }

    private static final List<String> FIRST_CHOICE = List.of("plan", "clarifications", "questions", "design");

    public static DocumentsPage of(Engine engine, String repoId, FeatureState s, String chosen) {
        String base = "/r/" + repoId + "/f/" + s.feature;
        List<Doc> docs = docs(engine, s);
        Doc selected = find(docs, chosen);
        for (String id : FIRST_CHOICE) {
            selected = selected == null || !selected.there() ? find(docs, id) : selected;
        }
        return new DocumentsPage(base, docs, local(engine, s, base), selected == null || !selected.there() ? null
                : selected(engine, repoId, s, base, selected));
    }

    /** The document with an ID, when it is there; else null. */
    static Doc document(Engine engine, FeatureState s, String id) {
        Doc d = find(docs(engine, s), id);
        return d == null || !d.there() ? null : d;
    }

    private static Doc find(List<Doc> docs, String id) {
        return id == null ? null : docs.stream().filter(d -> d.id().equals(id)).findFirst().orElse(null);
    }

    // ---- the committed documents ----

    private static List<Doc> docs(Engine engine, FeatureState s) {
        Paths p = engine.paths();
        String f = s.feature;
        StageFacts facts = new StageFacts(engine, s);
        List<Doc> out = new ArrayList<>();
        String design = facts.design();
        add(out, "design", "design/design.md", design == null ? "Your design document as text" : "Your design document as text, in "
                + design.replaceFirst(",.*$", ""), 1, null, "Tool, from your Word file", "Fixed", "", p.designMarkdown(f), null);
        for (InputModel.Source x : inputs(engine, f)) {
            boolean url = x.origin() != null && x.origin().url != null;
            add(out, "input-" + x.name(), "inputs/" + x.name() + "/", (url ? "Web page, " : "xlsx".equals(x.format()) ? "Spreadsheet, "
                    : "Extra document, ") + StageFacts.count(x.chunks().size(), "section"), 1, null, url
                    ? "Tool, from the page as fetched" : "Tool, from your " + format(x.format()) + " file", x.changed() == null
                    ? "Fixed" : "The original changed", x.changed() == null ? "" : "warn",
                    p.inputDir(f, x.name()).resolve("text.md"), x.origin() == null ? null : x.origin().sha256);
        }
        add(out, "description", "description.md", "Your description of the change", 1, null, "You", "Fixed", "", p.quickDescription(f), null);
        String notes = facts.notes();
        add(out, "notes", "notes.md", notes == null ? null : "Your direction: " + notes, 1, null, "You", "Add only", "",
                p.notesMd(f), null);
        String contract = facts.contractName();
        if (contract != null) {
            add(out, "contract", "contract/" + contract, "The API contract, pinned", 2, null, "Tool, copy of your file", "Pinned",
                    "", p.contractDir().resolve(contract), null);
        }
        String differences = facts.differences();
        add(out, "findings", "findings.md", differences == null ? "Differences between design and contract" : differences
                + " between design and contract", 3, null, "Tool", "Fixed", "", p.findingsMd(f), null);
        long open = facts.questions().stream().filter(QuestionRules::isOpen).count();
        long answered = facts.questions().stream().filter(q -> q.answer != null).count();
        int all = facts.questions().size();
        add(out, "questions", "questions.md", all == 0 ? "The questions with their answers" : StageFacts.count(all, "question")
                + " with their answers", 4, null, "Griller agent. Answers by " + answerers(facts.questions()), answered == all
                ? "All answered" : answered + " answered, " + open + " open", open == 0 ? "" : "warn", p.questionsMd(f), null);
        boolean locked = s.documents.clarifications.lockedAt != null;
        String clar = facts.clarifications();
        add(out, "clarifications", "clarifications.md", "The working spec" + (clar == null ? "" : ": " + clar),
                FeatureState.MODE_QUICK.equals(s.mode) && s.quick != null && !s.quick.apiChange ? 6 : 5, null,
                "Griller agent, reviewed by you", locked ? "Locked" : "Not locked yet", locked ? "ok" : "brand",
                p.clarificationsMd(f), locked ? s.documents.clarifications.acceptedBlob : null);
        add(out, "patches", "deviation-patches.yaml", "Changes to the contract's working copy that you were asked about", 5, null,
                "Griller agent, accepted or rejected by you", s.documents.patches.lockedAt != null ? "Locked" : "Not locked yet",
                s.documents.patches.lockedAt != null ? "ok" : "brand", p.deviationPatches(f), null);
        comments(out, "clarifications", facts, 5, locked, p.clarificationsReviewComments(f));
        boolean planLocked = s.documents.plan.lockedAt != null;
        String plan = facts.plan();
        add(out, "plan", "plan.md", (plan == null ? "The build plan" : plan) + ". Tasks are ticked by the tool only", 6, null,
                "Planner agent, reviewed by you", planLocked ? "Locked" : "Not locked yet", planLocked ? "ok" : "brand",
                p.planMd(f), planLocked ? s.documents.plan.acceptedBlob : null);
        comments(out, "plan", facts, 6, planLocked, p.planReviewComments(f));
        Path planReview = p.planReviewMd(f);
        if (Files.isRegularFile(planReview)) {
            // D-095: what the reviewer agent found in the plan; it warns and never stops the workflow
            int found = planReviewFindings(engine, f);
            doc(out, "plan-review", "reviews/plan-review.md", "Plan review: " + (found == 0 ? "nothing found"
                    : StageFacts.count(found, "finding") + " to read with the plan"), 6, null, "Reviewer agent", found == 0
                    ? "Nothing found" : "For you to decide", found == 0 ? "" : "warn", planReview, null);
        }
        boolean quick = FeatureState.MODE_QUICK.equals(s.mode);
        if (!quick && (s.stage >= 7 || Files.isRegularFile(p.auditReport(f, "plan")))) {
            report(out, engine, f, "plan", "plan ", 7, null);
        }
        for (int i = 1; i <= s.phases.size(); i++) {
            String id = "P" + i;
            Path review = p.reviewFindingsMd(f, i);
            String line = facts.review(id);
            if (Files.isRegularFile(review) || s.phase >= i) {
                int openBlocking = openBlocking(engine, f, id);
                doc(out, "p" + i + "-review", "reviews/p" + i + ".md", "Code review of phase " + i + (line == null ? "" : ": " + line), 9,
                        id, "Reviewer agent", line == null ? "Not written yet" : openBlocking > 0 ? StageFacts.count(openBlocking,
                        "blocking finding") + " open" : "No blocking finding open", openBlocking > 0 ? "warn" : "", review, null);
            }
            if (!quick && (Files.isRegularFile(p.auditReport(f, "p" + i)) || s.phase >= i)) {
                report(out, engine, f, "p" + i, "phase " + i + " ", 10, id);
            }
        }
        if (quick && (s.stage >= Stages.PHASE_FIRST || Files.isRegularFile(p.auditReport(f, "plan")))) {
            // a quick change has one branch and one pull request, and the tool names its report after the branch
            report(out, engine, f, "plan", "", 10, "P1");
        }
        return List.copyOf(out);
    }

    private static void comments(List<Doc> out, String doc, StageFacts facts, int stage, boolean closed, Path file) {
        String n = facts.comments(doc + ".md");
        if (Files.isRegularFile(file)) {
            add(out, doc + "-comments", "reviews/" + doc + ".md", n == null ? "Your comments" : "Your " + n, stage, null, "You", closed
                    ? "Closed" : "Open", "", file, null);
        }
    }

    private static void report(List<Doc> out, Engine engine, String feature, String name, String of, int stage, String phase) {
        Path file = engine.paths().auditReport(feature, name);
        doc(out, name + "-report", "reports/" + name + ".md", "Audit report for the " + of + "pull request", stage, phase, "Tool",
                Files.isRegularFile(file) ? "Fixed" : "Not written yet", "", file, null);
    }

    /** A document that is listed only once it is there. */
    private static void add(List<Doc> out, String id, String name, String what, int stage, String phase, String by, String state,
                            String tone, Path file, String hash) {
        if (what != null && Files.isRegularFile(file)) {
            doc(out, id, name, what, stage, phase, by, state, tone, file, hash);
        }
    }

    private static void doc(List<Doc> out, String id, String name, String what, int stage, String phase, String by, String state,
                            String tone, Path file, String hash) {
        boolean there = Files.isRegularFile(file);
        String h = !there ? null : hash != null ? hash : hash(file);
        out.add(new Doc(id, name, what, stage, phase, by, state, tone, h == null ? null : FindingsPage.shortHash(h),
                there ? file : null));
    }

    private static String hash(Path file) {
        try {
            return Ids.sha256(file);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static List<InputModel.Source> inputs(Engine engine, String feature) {
        try {
            return new GatherInputs(engine).list(feature);
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private static int planReviewFindings(Engine engine, String feature) {
        try {
            return ReviewFindings.read(engine.paths(), feature, ReviewFindings.PLAN).findings.size();
        } catch (RuntimeException e) {
            return 0;
        }
    }

    private static int openBlocking(Engine engine, String feature, String phase) {
        try {
            ReviewFindings f = ReviewFindings.read(engine.paths(), feature, phase);
            return f == null ? 0 : (int) f.findings.stream().filter(x -> x.isOpen() && x.isBlocking()).count();
        } catch (RuntimeException e) {
            return 0;
        }
    }

    private static String format(String format) {
        return switch (format == null ? "" : format.toLowerCase(Locale.ROOT)) {
            case "docx" -> "Word";
            case "xlsx" -> "Excel";
            case "pptx" -> "PowerPoint";
            case "html" -> "saved web";
            case "md" -> "Markdown";
            default -> "text";
        };
    }

    private static String answerers(List<Question> questions) {
        boolean others = questions.stream().anyMatch(q -> q.answer != null && q.answer.by != null
                && !Question.DEVELOPER.equals(q.answer.by));
        return others ? "you and others" : "you";
    }

    // ---- the records on this machine ----

    private static List<Local> local(Engine engine, FeatureState s, String base) {
        Paths p = engine.paths();
        long briefs = 0;
        long runs = 0;
        for (FeatureState.HistoryEntry h : s.history) {
            if ("step.issued".equals(h.event) && h.detail != null && "agent".equals(String.valueOf(h.detail.get("kind")))) {
                runs++;
                String brief = h.detail.get("brief") == null ? "" : h.detail.get("brief").toString().replace('\\', '/');
                briefs += brief.matches(".*/[0-9a-f]{16}\\.md") && Files.isRegularFile(p.briefFile(brief.substring(
                        brief.lastIndexOf('/') + 1, brief.length() - 3))) ? 1 : 0;
            }
        }
        long failed = s.work.values().stream().flatMap(w -> w.attempts.stream()).filter(a -> a.ref != null).count();
        long approvals = new ApprovalLog(p).read(s.feature).size();
        String trail = base + "/audit";
        return List.of(
                new Local("Agent briefs", "Exactly what each agent was given", briefs, trail + "?show=agent-run", "Open one from its run"),
                new Local("Agent runs", "Each agent's steps, read from Copilot's own log for as long as Copilot keeps it", runs, trail
                        + "?show=agent-run", "The runs"),
                new Local("Approvals", "What each agent asked to do in a run from this UI, and what you decided", approvals, trail
                        + "?show=approval", "The approvals"),
                new Local("Check results", "Each full check by the tool, with its output", files(p.prechecksDir(s.feature)), trail
                        + "?show=check", "The checks"),
                new Local("Failed attempts", "The code of each failed attempt, kept out of the branch", failed, base + "/stages/8",
                        "Open one from its task"));
    }

    private static long files(Path dir) {
        if (!Files.isDirectory(dir)) {
            return 0;
        }
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(x -> x.getFileName().toString().matches("PC-\\d+\\.json")).count();
        } catch (java.io.IOException e) {
            return 0;
        }
    }

    // ---- the selected document ----

    private static Selected selected(Engine engine, String repoId, FeatureState s, String base, Doc d) {
        Predicate<Trail.Entry> about = about(d);
        List<Trail.Entry> history = Trails.of(engine, repoId, s, Trails.usage(engine, s.feature)).stream()
                .filter(e -> e.kind() != Trail.Kind.APPROVAL && !e.minor() && about.test(e)).toList();
        return new Selected(d, text(d, s), open(base, d), history, usedBy(d.id(), FeatureState.MODE_QUICK.equals(s.mode)), compare(s, base, d.id()));
    }

    /** The record and the plan open in their review view; every other document on a page of its own. */
    static String open(String base, Doc d) {
        return switch (d.id()) {
            case "clarifications" -> base + "/stages/5";
            case "plan" -> base + "/stages/6";
            default -> base + "/documents/" + d.id();
        };
    }

    /** Which entries of the trail are about a document. */
    private static Predicate<Trail.Entry> about(Doc d) {
        // "plan.md" is not the "reports/plan.md" of another entry
        java.util.regex.Pattern name = java.util.regex.Pattern.compile((d.name().contains("/") ? "" : "(?<![\\w/-])")
                + java.util.regex.Pattern.quote(d.name()));
        Predicate<Trail.Entry> named = e -> name.matcher(e.text() + " " + e.proof()).find();
        return switch (d.id()) {
            case "design" -> e -> e.text().contains("the design document") || e.text().startsWith("Read the design in again");
            case "notes" -> e -> e.text().matches("(?:Added|Withdrew) the note .*");
            case "contract" -> e -> e.text().startsWith("Pinned the API contract");
            case "findings" -> e -> e.text().startsWith("Compared the design's mapping table");
            case "questions" -> e -> e.stage() == 4 && e.who() == Trail.Who.AGENT || e.text().startsWith("Answered ");
            case "clarifications" -> named.or(e -> e.stage() == 5 && e.who() == Trail.Who.AGENT
                    || e.stage() == 5 && e.text().startsWith("Commented on ") || e.text().contains("late answer")
                    || e.text().endsWith("wrote the technical requirements."));
            case "plan" -> named.or(e -> e.stage() == 6 && e.kind() == Trail.Kind.AGENT_RUN && e.actor().equals("Planner")
                    || e.stage() == 6 && e.text().startsWith("Commented on ") || e.text().contains("plan revision"));
            case "patches" -> named.or(e -> e.text().contains("change to the contract's working copy"));
            case "clarifications-comments" -> e -> e.stage() == 5 && e.text().startsWith("Commented on ");
            case "plan-comments" -> e -> e.stage() == 6 && e.text().startsWith("Commented on ");
            case "plan-review" -> e -> e.stage() == 6 && (e.actor().equals("Reviewer") || e.text().contains("plan review"));
            default -> d.id().endsWith("-review") ? e -> e.stage() == 9 && d.phase().equals(e.phase())
                    && (e.actor().equals("Reviewer") || e.text().contains("review round")) : d.id().startsWith("input-")
                    ? e -> e.stage() <= 1 && e.text().contains(d.id().substring("input-".length())) : named;
        };
    }

    private static String text(Doc d, FeatureState s) {
        return switch (d.id()) {
            case "design" -> "The text the tool made from your design. The agents read this, not the Word file.";
            case "notes" -> "Your direction, as you typed it. A note ranks like your answer to a question. It is never edited: a wrong one is "
                    + "withdrawn and replaced.";
            case "contract" -> "The tool's copy of the contract. The build follows it, with the changes you accepted in stage 5.";
            case "findings" -> "Each difference between the design's mapping table and the contract, with both sides quoted.";
            case "questions" -> "Every question with who can answer it, the answer as given, and who gave it.";
            case "clarifications" -> "The working spec. The plan and the build follow it. " + (s.documents.clarifications.lockedAt == null
                    ? "It is locked when the plan stage opens." : "It was locked when the plan stage opened; a later change needs a "
                    + "recorded reason.");
            case "plan" -> "The phases and tasks the build follows. The tool ticks a task when its check is green; no agent can. "
                    + (s.documents.plan.lockedAt == null ? "It is locked when " + (FeatureState.MODE_QUICK.equals(s.mode) ? "the build starts."
                    : "its pull request goes out.") : "It was locked when " + (FeatureState.MODE_QUICK.equals(s.mode)
                    ? "the build started" : "its pull request went out") + "; a later change is a recorded revision.");
            case "description" -> "What you asked for, as you typed it. A quick change starts from this instead of a design document.";
            case "patches" -> "Where the record differs from the pinned contract, as a change to the tool's working copy of it. The pinned "
                    + "file is never changed.";
            case "clarifications-comments", "plan-comments" -> "Your comments, as you typed them. Sending them back runs the agent on them.";
            case "plan-review" -> "What the reviewer agent found in the plan before its pull request, with the proof of each finding. "
                    + "The planner answered the findings once. Nobody checked them again, and they never stop the workflow: read the "
                    + "plan against each one, and send the plan back with a comment where you disagree.";
            default -> d.id().endsWith("-review") ? "What the reviewer agent found in this phase, with the proof of each finding and how it "
                    + "ended." : d.id().endsWith("-report") ? "What a reviewer needs to judge the pull request: what was asked, who answered, "
                    + "every override with its reason, and which commits an agent wrote." : "The text the tool made from your document. The "
                    + "agents read this, not the original.";
        };
    }

    private static String usedBy(String id, boolean quick) {
        if (quick) {
            switch (id) {
                case "notes", "description" -> {
                    return "6 Plan reads it.";
                }
                case "clarifications" -> {
                    return "6 Plan, 8 Build and 9 Code review read it.";
                }
                case "plan" -> {
                    return "8 Build and 9 Code review read it.";
                }
                default -> {
                    // the same as in the full workflow
                }
            }
        }
        return switch (id) {
            case "design" -> "3 Check design against contract, 4 Questions and 5 Clarifications record read it.";
            case "notes" -> "4 Questions and 5 Clarifications record read it.";
            case "contract" -> "3 Check design against contract, 4 Questions and 8 Build read it.";
            case "description" -> "6 Plan reads it.";
            case "patches" -> "8 Build reads the contract with the accepted changes.";
            case "findings" -> "4 Questions, 5 Clarifications record and 6 Plan read it.";
            case "questions" -> "5 Clarifications record reads it.";
            case "clarifications" -> "6 Plan, 7 Plan pull request, 8 Build and 9 Code review read it.";
            case "plan" -> "7 Plan pull request, 8 Build and 9 Code review read it.";
            case "plan-review" -> "6 Plan gives it to the planner once. 7 Plan pull request lists it in the audit report.";
            default -> id.startsWith("input-") ? "4 Questions reads it." : id.endsWith("-review") ? "10 Phase pull request reads it."
                    : null;
        };
    }
}
