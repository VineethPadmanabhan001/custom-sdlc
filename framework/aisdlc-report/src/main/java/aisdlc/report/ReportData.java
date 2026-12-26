package aisdlc.report;

import aisdlc.core.AisdlcException;
import aisdlc.core.Config;
import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import aisdlc.core.TextFiles;
import aisdlc.contract.DeviationsFile;
import aisdlc.plan.PlanDoc;
import aisdlc.questions.ClarificationsDoc;
import aisdlc.questions.Question;
import aisdlc.questions.QuestionService;
import aisdlc.vcs.GitCli;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Everything the reports read for one feature, loaded once: state, config, plan, clarifications, deviations, git. */
final class ReportData {

    private static final Pattern PHASE_SHORT = Pattern.compile("^p(\\d+)$");
    private static final Pattern GQ = Pattern.compile("GQ-\\d+");

    /** A branch of the feature: the plan branch, or the branch of one phase. */
    record BranchInfo(String branch, String shortName, boolean isPlan, int number, FeatureState.Phase phase, String base) {
        String phaseId() {
            return isPlan ? null : "P" + number;
        }
    }

    final ReportEnv env;
    final String feature;
    final Paths paths;
    final FeatureState state;
    final Config config;
    final PlanDoc plan;
    final ClarificationsDoc clarifications;
    final DeviationsFile deviations;
    final QuestionService questions;
    final GitCli git;
    final String generatedAt;

    ReportData(ReportEnv env, String feature) {
        this.env = env;
        this.feature = feature;
        this.paths = env.paths();
        this.state = env.store().read(feature);
        this.config = env.config();
        Path planFile = paths.planMd(feature);
        this.plan = Files.isRegularFile(planFile) ? PlanDoc.read(planFile) : null;
        Path clar = paths.clarificationsMd(feature);
        this.clarifications = Files.isRegularFile(clar) ? ClarificationsDoc.parse(TextFiles.read(clar)) : null;
        this.deviations = DeviationsFile.read(paths.deviationsFile());
        this.questions = new QuestionService(env.root(), feature, env.clock(), env.templates());
        this.git = new GitCli(env.root(), env.runner());
        this.generatedAt = env.clock().iso();
    }

    // ---- branches ----

    /** The branch's kind and place. A usage error when the name is not a branch of this feature. */
    BranchInfo branch(String branch) {
        if (branch == null || branch.isBlank()) {
            throw AisdlcException.usage("a branch name is needed");
        }
        String shortName = Paths.shortName(branch);
        String prefix = config.getString("branches.prefix", "aisdlc");
        for (FeatureState.Phase p : state.phases) {
            if (branch.equals(p.branch)) {
                int n = phaseNumber(p.id);
                return new BranchInfo(branch, shortName, false, n, p, p.base != null ? p.base : baseOf(n, prefix));
            }
        }
        Matcher m = PHASE_SHORT.matcher(shortName);
        if (m.matches() && branch.startsWith(prefix + "/" + feature + "/")) {
            int n = Integer.parseInt(m.group(1));
            return new BranchInfo(branch, shortName, false, n, state.phaseById("P" + n), baseOf(n, prefix));
        }
        String planBranch = state.branches.get("plan");
        if (branch.equals(planBranch) || (shortName.equals("plan") && branch.startsWith(prefix + "/" + feature + "/"))) {
            return new BranchInfo(branch, "plan", true, 0, null, config.getString("branches.base", "main"));
        }
        throw AisdlcException.usage("'" + branch + "' is not a branch of feature " + feature + " (the plan branch is "
                + planBranch + ")");
    }

    private String baseOf(int n, String prefix) {
        if (n <= 1) {
            String plan = state.branches.get("plan");
            return plan != null ? plan : Paths.planBranch(prefix, feature);
        }
        return Paths.phaseBranch(prefix, feature, n - 1);
    }

    static int phaseNumber(String id) {
        try {
            return Integer.parseInt(id.substring(1));
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /** The feature's branches in stack order: the plan branch (unless stage 7 was skipped), then each phase's. */
    List<String> branchNames() {
        List<String> out = new ArrayList<>();
        String plan = state.branches.get("plan");
        boolean planSkipped = state.skipped.stream().anyMatch(s -> s.stage == 7);
        if (plan != null && !planSkipped) {
            out.add(plan);
        }
        for (FeatureState.Phase p : state.phases) {
            if (p.branch != null) {
                out.add(p.branch);
            }
        }
        return out;
    }

    /** The last PR record of a branch, or null. */
    FeatureState.Pr prFor(String branch) {
        FeatureState.Pr found = null;
        for (FeatureState.Pr p : state.prs) {
            if (branch.equals(p.branch)) {
                found = p;
            }
        }
        return found;
    }

    /** The PR record just below a branch in the stack: the phase below, or the plan PR for P1. Null for the plan. */
    FeatureState.Pr prBelow(BranchInfo info) {
        if (info.isPlan()) {
            return null;
        }
        String below = info.number() <= 1 ? state.branches.get("plan")
                : Paths.phaseBranch(config.getString("branches.prefix", "aisdlc"), feature, info.number() - 1);
        return below == null ? null : prFor(below);
    }

    // ---- plan ----

    List<PlanDoc.Task> tasksOf(BranchInfo info) {
        if (plan == null || info.isPlan()) {
            return List.of();
        }
        return plan.phase(info.number()).map(PlanDoc.Phase::tasks).orElse(List.of());
    }

    String phaseTitle(BranchInfo info) {
        if (info.phase() != null && info.phase().title != null && !info.phase().title.isBlank()) {
            return info.phase().title;
        }
        if (plan != null && !info.isPlan()) {
            return plan.phase(info.number()).map(PlanDoc.Phase::title).orElse("");
        }
        return "";
    }

    /** The work items that belong to one phase, in creation order. */
    List<java.util.Map.Entry<String, FeatureState.Work>> workOf(String phaseId) {
        List<java.util.Map.Entry<String, FeatureState.Work>> out = new ArrayList<>();
        for (java.util.Map.Entry<String, FeatureState.Work> e : state.work.entrySet()) {
            if (phaseId.equals(e.getValue().phase)) {
                out.add(e);
            }
        }
        return out;
    }

    String escalationAgent() {
        return config.getString("agents.build-escalation", "aisdlc:builder-opus");
    }

    // ---- questions ----

    /** The first question ID in a value such as {@code GQ-004}, or null. */
    static String questionId(String value) {
        if (value == null) {
            return null;
        }
        Matcher m = GQ.matcher(value);
        return m.find() ? m.group() : null;
    }

    Optional<Question> question(String id) {
        if (id == null) {
            return Optional.empty();
        }
        try {
            return questions.get(id);
        } catch (AisdlcException e) {
            return Optional.empty();
        }
    }

    List<Question> allQuestions() {
        try {
            return questions.all();
        } catch (AisdlcException e) {
            return List.of();
        }
    }

    // ---- files that other packages write ----

    /** The newest green precheck result recorded for a branch, or null. */
    JsonNode lastGreenPrecheck(String branch) {
        Path dir = paths.prechecksDir(feature);
        if (!Files.isDirectory(dir)) {
            return null;
        }
        List<Path> files = new ArrayList<>();
        try (Stream<Path> s = Files.list(dir)) {
            s.filter(p -> p.getFileName().toString().matches("PC-\\d+\\.json")).forEach(files::add);
        } catch (IOException e) {
            throw AisdlcException.internal("cannot list " + dir + ": " + e.getMessage(), e);
        }
        files.sort(Collections.reverseOrder());
        for (Path f : files) {
            JsonNode n;
            try {
                n = Json.readTree(f);
            } catch (RuntimeException e) {
                continue;
            }
            if (n != null && "green".equals(text(n, "result")) && branch.equals(text(n, "branch"))) {
                return n;
            }
        }
        return null;
    }

    /** {@code reviews/plan-review.json} (D-095), or null when there is none. */
    JsonNode planReviewFile() {
        Path f = paths.planReviewJson(feature);
        if (!Files.isRegularFile(f)) {
            return null;
        }
        try {
            return Json.readTree(f);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** {@code reviews/pN.json}, or null when there is none. */
    JsonNode reviewFile(int phase) {
        Path f = paths.reviewFindingsJson(feature, phase);
        if (!Files.isRegularFile(f)) {
            return null;
        }
        try {
            return Json.readTree(f);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** {@code git rev-parse HEAD} in the team kit, or {@code none}. */
    String teamKitCommit() {
        Path dir = env.locations().teamDir();
        if (dir == null || !Files.isDirectory(dir)) {
            return "none";
        }
        return new GitCli(dir, env.runner()).tryOut("rev-parse", "HEAD").orElse("none");
    }

    /** The branch's tip commit: the local branch, else the remote-tracking one; empty when git knows neither. */
    Optional<String> tip(String branch) {
        Optional<String> local = git.branchTip(branch);
        if (local.isPresent()) {
            return local;
        }
        return git.trackingTip(config.getString("branches.remote", "origin"), branch);
    }

    // ---- small readers ----

    static String text(JsonNode n, String field) {
        if (n == null || !n.hasNonNull(field)) {
            return null;
        }
        return n.get(field).asText();
    }

    static Instant instant(String iso) {
        if (iso == null || iso.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(iso);
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
