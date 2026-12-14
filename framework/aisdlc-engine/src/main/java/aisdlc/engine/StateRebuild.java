package aisdlc.engine;

import aisdlc.contract.EffectiveContract;
import aisdlc.contract.PinFile;
import aisdlc.core.AisdlcException;
import aisdlc.core.Feature;
import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.Paths;
import aisdlc.core.TextFiles;
import aisdlc.plan.PlanDoc;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * {@code state rebuild} (O-18; DD-9): a new state file for a feature whose state file was lost, built from what git and
 * the feature folder still hold.
 * <ul>
 *   <li><b>Mode:</b> phase branches exist: {@code full}. Only the plan branch: {@code quick} when {@code description.md}
 *       exists, else {@code full}.</li>
 *   <li><b>Tasks:</b> from the ticks of {@code plan.md}: a ticked task is {@code done} ({@code by-hand} or
 *       {@code partial} when its {@code Finished by} says so); a split task is {@code superseded}.</li>
 *   <li><b>Stage:</b> the first phase with an open task: stage 8 of that phase; when every task is closed, stage 11.</li>
 *   <li><b>Lost:</b> PR numbers, attempts, timestamps and answers' history. {@code rebuiltAt} is set, and the reports say
 *       so (DD-9).</li>
 * </ul>
 * The three locked documents are accepted as they are now.
 */
public final class StateRebuild {

    private static final Pattern PHASE_BRANCH = Pattern.compile("^p(\\d+)$");

    /** What a rebuild made. */
    public record Result(String feature, String mode, int stage, int phase, int tasksDone, int tasksTotal, List<String> notes) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("feature", feature);
            m.put("mode", mode);
            m.put("stage", stage);
            m.put("phase", phase == 0 ? null : "P" + phase);
            m.put("tasksDone", tasksDone);
            m.put("tasksTotal", tasksTotal);
            m.put("notes", notes);
            return m;
        }
    }

    private final Engine engine;

    public StateRebuild(Engine engine) {
        this.engine = engine;
    }

    /** The only feature folder under {@code docs/aisdlc/} that has a {@code plan.md}; null when there is none or several. */
    public static String guessFeature(Path repoRoot) {
        Path docs = new Paths(repoRoot).docsRoot();
        if (!Files.isDirectory(docs)) {
            return null;
        }
        List<String> found = new ArrayList<>();
        try (Stream<Path> s = Files.list(docs)) {
            s.filter(Files::isDirectory).filter(p -> Feature.isValid(p.getFileName().toString()))
                    .filter(p -> Files.isRegularFile(p.resolve("plan.md"))).forEach(p -> found.add(p.getFileName().toString()));
        } catch (IOException e) {
            return null;
        }
        return found.size() == 1 ? found.get(0) : null;
    }

    public Result rebuild(String feature) {
        Feature.require(feature);
        if (engine.store().exists(feature)) {
            throw AisdlcException.refused("feature " + feature + " has a state file; rebuild is for a lost one. "
                    + "`aisdlc check state` says whether the file is sound");
        }
        Paths paths = engine.paths();
        Path planFile = paths.planMd(feature);
        if (!Files.isRegularFile(planFile)) {
            throw AisdlcException.refused("there is no " + paths.rel(planFile) + ", so there is nothing to rebuild from");
        }
        Git git = engine.git();
        String prefix = engine.config().getString("branches.prefix", "aisdlc");
        String planBranch = Paths.planBranch(prefix, feature);
        List<String> phaseBranches = phaseBranches(prefix, feature);
        String mode = !phaseBranches.isEmpty() || !Files.isRegularFile(paths.quickDescription(feature))
                ? FeatureState.MODE_FULL : FeatureState.MODE_QUICK;
        String now = engine.clock().iso();
        FeatureState s = FeatureState.create(feature, mode, engine.clock());
        s.branches.put("plan", planBranch);
        List<String> notes = new ArrayList<>();
        if (FeatureState.MODE_QUICK.equals(mode)) {
            quick(s, paths.quickDescription(feature), now);
        }
        PlanDoc plan = PlanDoc.read(planFile);
        int done = 0;
        int total = 0;
        int openPhase = 0;
        for (PlanDoc.Phase ph : plan.phases()) {
            FeatureState.Phase p = new FeatureState.Phase();
            p.id = ph.id();
            p.title = ph.title();
            String branch = Paths.phaseBranch(prefix, feature, ph.number());
            if (git.branchExists(branch)) {
                String base = ph.number() == 1 ? planBranch : Paths.phaseBranch(prefix, feature, ph.number() - 1);
                p.branch = branch;
                p.base = base;
                Git.Result mb = git.exec("merge-base", base, branch);
                p.baseCommit = mb.exitCode() == 0 ? mb.out().trim() : null;
                p.createdAt = now;
            }
            s.phases.add(p);
            for (PlanDoc.Task t : ph.tasks()) {
                total++;
                if (t.isClosed()) {
                    FeatureState.Work w = new FeatureState.Work();
                    w.kind = t.isContractSetup() ? "contract-setup" : "task";
                    w.phase = ph.id();
                    w.status = t.isSuperseded() ? "superseded" : statusOf(t.finishedBy());
                    w.finishedBy = t.ticked() && !t.finishedBy().isBlank() ? t.finishedBy() : null;
                    s.work.put(t.id(), w);
                    if (t.ticked()) {
                        done++;
                    }
                } else if (openPhase == 0) {
                    openPhase = ph.number();
                }
            }
        }
        int phaseNo;
        if (openPhase > 0) {
            s.stage = Stages.PHASE_FIRST;
            phaseNo = openPhase;
        } else {
            s.stage = Stages.FINISH;
            phaseNo = Math.max(1, plan.phases().size());
        }
        s.phase = phaseNo;
        DocumentLocks locks = new DocumentLocks(engine);
        for (String doc : DocumentLocks.NAMES) {
            FeatureState.DocLock l = DocumentLocks.lockOf(s, doc);
            l.acceptedBlob = locks.blobOf(feature, doc);
            l.lockedAt = now;
        }
        for (PlanDoc.LogEntry e : plan.revisionLog()) {
            FeatureState.Revision r = new FeatureState.Revision();
            r.id = e.id();
            r.kind = e.kind();
            r.reason = e.reason();
            r.by = e.askedBy() != null && e.askedBy().startsWith("jar") ? "jar" : "developer";
            r.at = e.date();
            r.added = new ArrayList<>(e.added());
            r.changed = new ArrayList<>(e.changed());
            r.superseded = new ArrayList<>(e.superseded());
            s.plan.revisions.add(r);
        }
        s.plan.attempts = 1;
        contract(s, notes);
        s.rebuiltAt = now;
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("mode", mode);
        d.put("stage", s.stage);
        d.put("phase", "P" + phaseNo);
        d.put("tasksDone", done);
        d.put("tasksTotal", total);
        s.record(engine.clock(), "state.rebuilt", d);
        engine.store().create(s);
        new Guards(engine).install();
        notes.add("PR numbers, attempts and the timestamps before " + now + " are lost; the reports say so (rebuiltAt).");
        notes.add("The questions' files and the documents were not touched.");
        return new Result(feature, mode, s.stage, phaseNo, done, total, notes);
    }

    private static String statusOf(String finishedBy) {
        return switch (finishedBy == null ? "" : finishedBy.strip()) {
            case "developer" -> "by-hand";
            case "partial" -> "partial";
            default -> "done";
        };
    }

    private List<String> phaseBranches(String prefix, String feature) {
        List<String> out = new ArrayList<>();
        Git.Result r = engine.git().exec("for-each-ref", "--format=%(refname:short)", "refs/heads/" + prefix + "/" + feature + "/");
        if (r.exitCode() == 0) {
            for (String line : r.out().split("\n")) {
                String last = line.strip();
                last = last.substring(last.lastIndexOf('/') + 1);
                Matcher m = PHASE_BRANCH.matcher(last);
                if (m.matches()) {
                    out.add(line.strip());
                }
            }
        }
        return out;
    }

    /** The one-line description and the API question, as {@code start} wrote them into {@code description.md}. */
    private void quick(FeatureState s, Path file, String now) {
        String text = TextFiles.read(file);
        String description = "";
        boolean api = false;
        for (String block : text.split("\n\\s*\n")) {
            String b = block.strip();
            if (b.startsWith("#")) {
                continue;
            }
            if (b.toLowerCase(java.util.Locale.ROOT).startsWith("api change:")) {
                api = b.toLowerCase(java.util.Locale.ROOT).contains("yes");
            } else if (description.isEmpty()) {
                description = b.replaceAll("\\s*\\R\\s*", " ");
            }
        }
        s.quick = new FeatureState.Quick();
        s.quick.description = description;
        s.quick.apiChange = api;
        List<Integer> stages = api ? List.of(1, 3, 4, 7) : List.of(1, 2, 3, 4, 5, 7);
        for (int stage : stages) {
            String reason = api || (stage != 2 && stage != 5) ? StartService.QUICK_REASON : StartService.QUICK_NO_API_REASON;
            s.skipped.add(new FeatureState.Skip(stage, reason, now));
        }
    }

    private void contract(FeatureState s, List<String> notes) {
        try {
            if (!Files.isRegularFile(engine.paths().pinFile())) {
                return;
            }
            PinFile pin = PinFile.read(engine.paths().pinFile());
            FeatureState.ContractRef c = new FeatureState.ContractRef();
            c.name = pin.name();
            c.pinnedSha256 = pin.sha256;
            c.checkedSha256 = pin.sha256;
            c.effectiveSha256 = new EffectiveContract(engine.root(), engine.clock(), engine.config()).currentSha256();
            s.contract = c;
        } catch (AisdlcException e) {
            notes.add("The pinned contract could not be read (" + e.getMessage() + "); the contract record is empty.");
        }
    }
}
