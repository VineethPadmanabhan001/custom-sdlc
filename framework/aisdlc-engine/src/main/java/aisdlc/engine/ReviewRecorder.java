package aisdlc.engine;

import aisdlc.build.BuildStore;
import aisdlc.build.TestRunResult;
import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import aisdlc.core.TreeState;
import aisdlc.plan.PlanDoc;
import aisdlc.questions.ClarificationsDoc;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * What {@code aisdlc review record} does (spec section 8.6): the reviewer's way to write {@code reviews/p<n>.json}. The
 * phase and the round come from the open reviewer step; nothing is recorded without one.
 *
 * <p>The jar refuses a finding without proof (R-26):
 * <ul>
 *   <li>a test run ({@code --test-run T-0007}) must exist, be red and have run on the current tree (the tree hash,
 *       section 9.2): a run on an older tree proves nothing about this code;</li>
 *   <li>a reference ({@code --ref <file>:<line> --against <ID>}) needs an existing file inside the repo, a line within
 *       its length, and an ID that exists in {@code clarifications.md} (an {@code FR-}, {@code C-}, {@code D-} or
 *       {@code A-} item) or in {@code plan.md} (a task ID; in quick mode also its {@code QR-} requirement).</li>
 * </ul>
 * Every call renders {@code reviews/p<n>.md} again. The read, change and write of the file happen under the state
 * lock, so two calls never overwrite each other.
 */
public final class ReviewRecorder {

    /** The IDs a reference may name (spec 8.6). {@code QR-} is quick mode's requirement. */
    static final Pattern AGAINST = Pattern.compile("(FR|C|D|A|QR)-\\d+|P\\d+-T\\d+");

    private final Engine engine;

    public ReviewRecorder(Engine engine) {
        this.engine = engine;
    }

    /** A new finding, as the command gives it. */
    public record NewFinding(String severity, String title, String detail, String task, String testRun, String ref,
                             String against) {
    }

    /** What a call recorded. */
    public record Recorded(String id, String phase, int round, String status, String message) {
    }

    // ---- a new finding ----

    public Recorded record(String feature, NewFinding req) {
        Open open = open(feature);
        String severity = req.severity();
        if (!ReviewFindings.BLOCKING.equals(severity) && !ReviewFindings.NON_BLOCKING.equals(severity)) {
            throw AisdlcException.usage("--severity must be blocking or non-blocking, not '" + severity + "'");
        }
        if (blank(req.title())) {
            throw AisdlcException.usage("--title is required");
        }
        if (blank(req.detail())) {
            throw AisdlcException.usage("--detail is required");
        }
        String task = blank(req.task()) ? null : req.task().strip();
        if (task != null) {
            checkTask(feature, open.phase, task);
        }
        ReviewFindings.Proof proof = proof(feature, req);
        return engine.store().locked(() -> {
            ReviewFindings f = ReviewFindings.read(engine.paths(), feature, open.phase);
            ReviewFindings.Finding x = new ReviewFindings.Finding();
            x.id = f.nextId(engine.paths(), feature);
            x.round = open.round;
            x.severity = severity;
            x.title = Briefs.oneLine(req.title());
            x.detail = req.detail().strip();
            x.task = task;
            x.proof = proof;
            x.status = ReviewFindings.OPEN;
            f.findings.add(x);
            f.write(engine.paths(), feature);
            return new Recorded(x.id, open.phase, open.round, x.status, "Recorded " + x.id + " (" + severity + ", "
                    + proof.describe() + ") for phase " + open.phase + ", round " + open.round + ".");
        });
    }

    // ---- a status change ----

    public Recorded update(String feature, String findingId, String status, String note, String testRun) {
        Open open = open(feature);
        if (!ReviewFindings.OPEN.equals(status) && !ReviewFindings.RESOLVED.equals(status)) {
            throw AisdlcException.usage("--status must be open or resolved, not '" + status + "'");
        }
        if (blank(note)) {
            throw AisdlcException.usage("--note is required: say what the code does now");
        }
        if (!blank(testRun)) {
            TestRunResult run = testRun(feature, testRun.strip());
            boolean wantGreen = ReviewFindings.RESOLVED.equals(status);
            if (wantGreen && !run.green()) {
                throw AisdlcException.refused("test run " + run.id + " is " + run.result + ": a finding is resolved by a "
                        + "green run, on the tree as it is now");
            }
            if (!wantGreen && !run.red()) {
                throw AisdlcException.refused("test run " + run.id + " is " + run.result + ": a finding stays open by a "
                        + "red run, on the tree as it is now");
            }
        }
        return engine.store().locked(() -> {
            ReviewFindings f = ReviewFindings.read(engine.paths(), feature, open.phase);
            ReviewFindings.Finding x = f.find(findingId);
            if (x == null) {
                throw AisdlcException.usage("phase " + open.phase + " has no finding " + findingId
                        + (f.findings.isEmpty() ? " (it has none yet)" : "; its findings are "
                        + String.join(", ", f.findings.stream().map(y -> y.id).toList())));
            }
            f.setStatus(x, status, "reviewer", note.strip() + (blank(testRun) ? "" : " (test run " + testRun.strip() + ")"),
                    open.round, engine.clock().iso());
            f.write(engine.paths(), feature);
            return new Recorded(x.id, open.phase, open.round, x.status, "Set " + x.id + " to " + status + " (phase "
                    + open.phase + ", round " + open.round + ").");
        });
    }

    // ---- the file form (A16) ----

    private static final java.util.Set<String> NEW_FIELDS = java.util.Set.of("severity", "title", "detail", "task", "testRun",
            "ref", "against");
    private static final java.util.Set<String> UPDATE_FIELDS = java.util.Set.of("finding", "status", "note", "testRun");

    /**
     * {@code review record --from <file>} (A16): the same as the flags, from a JSON object in a file inside the feature
     * folder, so a detail with {@code ;}, {@code |}, {@code &} or quotes never goes through a shell. A new finding has
     * {@code severity}, {@code title}, {@code detail}, {@code task} and a proof ({@code testRun}, or {@code ref} and
     * {@code against}); a status change has {@code finding}, {@code status}, {@code note} and maybe {@code testRun}. The
     * reviewer may not delete files, so the jar deletes the file once the call is recorded.
     */
    public Recorded recordFrom(String feature, java.nio.file.Path given) {
        java.nio.file.Path file = given.isAbsolute() ? given : engine.root().resolve(given);
        java.nio.file.Path real;
        java.nio.file.Path dir;
        try {
            if (!java.nio.file.Files.isRegularFile(file)) {
                throw AisdlcException.usage("no such file: " + given);
            }
            real = file.toRealPath();
            java.nio.file.Path featureDir = engine.paths().featureDir(aisdlc.core.Feature.require(feature));
            dir = java.nio.file.Files.isDirectory(featureDir) ? featureDir.toRealPath() : featureDir.toAbsolutePath().normalize();
        } catch (java.io.IOException e) {
            throw AisdlcException.usage("cannot read " + given + ": " + e.getMessage());
        }
        if (!real.startsWith(dir)) {
            throw AisdlcException.usage("--from must be a file inside the feature folder (" + engine.featureRel(feature) + ")");
        }
        com.fasterxml.jackson.databind.JsonNode n;
        try {
            n = aisdlc.core.Json.parse(aisdlc.core.TextFiles.read(real));
        } catch (RuntimeException e) {
            throw AisdlcException.usage(given + " is not valid JSON: " + e.getMessage());
        }
        if (n == null || !n.isObject()) {
            throw AisdlcException.usage(given + " must hold one JSON object");
        }
        boolean update = n.has("finding");
        java.util.Set<String> allowed = update ? UPDATE_FIELDS : NEW_FIELDS;
        n.fieldNames().forEachRemaining(f -> {
            if (!allowed.contains(f)) {
                throw AisdlcException.usage("field '" + f + "' is not allowed in " + given + " (allowed: "
                        + String.join(", ", new java.util.TreeSet<>(allowed)) + ")");
            }
        });
        Recorded r = update
                ? update(feature, text(n, "finding"), text(n, "status"), text(n, "note"), text(n, "testRun"))
                : record(feature, new NewFinding(text(n, "severity"), text(n, "title"), text(n, "detail"), text(n, "task"),
                        text(n, "testRun"), text(n, "ref"), text(n, "against")));
        try {
            java.nio.file.Files.deleteIfExists(real);
        } catch (java.io.IOException e) {
            // recorded; a file left behind is harmless
        }
        return r;
    }

    private static String text(com.fasterxml.jackson.databind.JsonNode n, String field) {
        com.fasterxml.jackson.databind.JsonNode v = n.get(field);
        if (v == null || v.isNull()) {
            return null;
        }
        if (!v.isValueNode()) {
            throw AisdlcException.usage("field '" + field + "' must be text");
        }
        return v.asText();
    }

    // ---- the open reviewer step ----

    private record Open(String phase, int round) {
    }

    private Open open(String feature) {
        FeatureState s = engine.store().read(feature);
        OpenStepView step = OpenStepView.of(s.openStep);
        if (step == null || !step.isAgent() || !"reviewer".equals(step.role())) {
            throw AisdlcException.refused("no reviewer step is open for " + feature + ": `review record` is for the reviewer "
                    + "agent, while its step runs (stage 9)");
        }
        String phase = step.dataString(ReviewStage.D_PHASE);
        int round = step.dataInt(ReviewStage.D_ROUND, 0);
        if (phase == null || round < 1) {
            throw AisdlcException.refused("the open reviewer step " + step.id() + " names no phase or round");
        }
        return new Open(phase, round);
    }

    // ---- proof ----

    private ReviewFindings.Proof proof(String feature, NewFinding req) {
        boolean hasRun = !blank(req.testRun());
        boolean hasRef = !blank(req.ref()) || !blank(req.against());
        if (hasRun == hasRef) {
            throw AisdlcException.usage(hasRun ? "give one proof: --test-run, or --ref with --against, not both"
                    : "a finding needs proof (R-26): --test-run <T-id> of a red run, or --ref <file>:<line> --against <ID>");
        }
        ReviewFindings.Proof p = new ReviewFindings.Proof();
        if (hasRun) {
            TestRunResult run = testRun(feature, req.testRun().strip());
            if (!run.red()) {
                throw AisdlcException.refused("test run " + run.id + " is " + run.result + ": only a red run proves a "
                        + "finding. Run `aisdlc test <selector>` on a test that fails on this tree");
            }
            p.kind = ReviewFindings.PROOF_TEST;
            p.testRun = run.id;
            p.selector = run.selector;
            return p;
        }
        if (blank(req.ref()) || blank(req.against())) {
            throw AisdlcException.usage("a reference needs both --ref <file>:<line> and --against <ID>");
        }
        String ref = req.ref().strip().replace('\\', '/');
        int colon = ref.lastIndexOf(':');
        if (colon <= 0 || colon == ref.length() - 1) {
            throw AisdlcException.usage("--ref must look like <file>:<line>, not '" + req.ref() + "'");
        }
        String file = ref.substring(0, colon);
        int line;
        try {
            line = Integer.parseInt(ref.substring(colon + 1).strip());
        } catch (NumberFormatException e) {
            throw AisdlcException.usage("--ref must end in a line number: '" + req.ref() + "'");
        }
        int length = fileLines(file);
        if (line < 1 || line > length) {
            throw AisdlcException.refused("line " + line + " is outside " + file + " (it has " + length + " lines)");
        }
        String against = req.against().strip();
        if (!AGAINST.matcher(against).matches()) {
            throw AisdlcException.usage("--against must name an FR-, C-, D- or A- ID, or a task ID such as P1-T2, not '"
                    + against + "'");
        }
        if (!knownIds(feature).contains(against)) {
            throw AisdlcException.refused(against + " is not in " + engine.featureRel(feature) + "clarifications.md or plan.md");
        }
        p.kind = ReviewFindings.PROOF_REFERENCE;
        p.file = file;
        p.line = line;
        p.against = against;
        return p;
    }

    /** The recorded run, which must have run on the current tree. */
    private TestRunResult testRun(String feature, String id) {
        Optional<TestRunResult> found = new BuildStore(engine.paths()).testRun(feature, id);
        if (found.isEmpty()) {
            throw AisdlcException.refused("no test run " + id + " exists for " + feature + ". `aisdlc test <selector>` prints "
                    + "the run ID");
        }
        TestRunResult run = found.get();
        String now = new TreeState(engine.root()).hash(feature);
        if (run.treeHash == null || !run.treeHash.equals(now)) {
            throw AisdlcException.refused("test run " + id + " ran on an earlier tree; the code has changed since. Run the "
                    + "test again and use the new run ID");
        }
        return run;
    }

    /** The number of lines of a repo file; a file outside the repo, a missing one or a folder is refused. */
    private int fileLines(String file) {
        if (file.startsWith("/") || file.matches("^[A-Za-z]:.*") || java.util.Arrays.asList(file.split("/")).contains("..")) {
            throw AisdlcException.usage("--ref names a file relative to the repo root, without '..': '" + file + "'");
        }
        Path root = engine.root();
        Path path = root.resolve(file).normalize();
        if (!path.startsWith(root) || !Files.isRegularFile(path)) {
            throw AisdlcException.refused("the file " + file + " does not exist in the repo");
        }
        try {
            byte[] bytes = Files.readAllBytes(path);
            if (bytes.length == 0) {
                return 0;
            }
            int n = 0;
            for (byte b : bytes) {
                if (b == '\n') {
                    n++;
                }
            }
            return bytes[bytes.length - 1] == '\n' ? n : n + 1;
        } catch (IOException e) {
            throw AisdlcException.internal("cannot read " + file + ": " + e.getMessage(), e);
        }
    }

    // ---- IDs ----

    /** Requirement, clarification, deviation and assumption IDs of {@code clarifications.md}, and the plan's task IDs. */
    Set<String> knownIds(String feature) {
        Set<String> ids = new LinkedHashSet<>();
        Path clar = engine.paths().clarificationsMd(feature);
        if (Files.isRegularFile(clar)) {
            ClarificationsDoc doc = ClarificationsDoc.parse(TextFiles.read(clar));
            doc.items().forEach(i -> ids.add(i.id()));
            doc.requirements().forEach(r -> ids.add(r.id()));
        }
        Path plan = engine.paths().planMd(feature);
        if (Files.isRegularFile(plan)) {
            for (PlanDoc.Task t : PlanDoc.parse(TextFiles.read(plan)).tasks()) {
                ids.add(t.id());
                for (String r : t.requirements()) {
                    if (r.startsWith("QR-")) {
                        ids.add(r);
                    }
                }
            }
        }
        return ids;
    }

    private void checkTask(String feature, String phase, String task) {
        Path plan = engine.paths().planMd(feature);
        if (!Files.isRegularFile(plan)) {
            throw AisdlcException.refused("--task " + task + ": the feature has no plan.md");
        }
        PlanDoc doc = PlanDoc.parse(TextFiles.read(plan));
        Optional<PlanDoc.Task> t = doc.task(task);
        if (t.isEmpty()) {
            throw AisdlcException.refused(task + " is not a task of plan.md");
        }
        if (!task.startsWith(phase + "-")) {
            throw AisdlcException.refused(task + " is not a task of phase " + phase + ", which this review covers");
        }
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
