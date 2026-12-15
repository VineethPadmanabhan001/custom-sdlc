package aisdlc.ui.web.retro;

import aisdlc.core.FeatureState;
import aisdlc.engine.Engine;
import aisdlc.engine.RetroEvidence;
import aisdlc.engine.RetroService;
import aisdlc.engine.Stages;
import aisdlc.ui.web.questions.FeatureAccess;
import aisdlc.ui.web.timeline.TimelineModel;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The data of the Retro screen (slice 2, 10.5; DD-32). It reads only; nothing is written to show the page:
 * <ul>
 *   <li>the evidence, gathered now by {@link RetroEvidence} (as {@code aisdlc retro --evidence}): the signals, each marked
 *       new when no reported retro run saw its key ({@code retro.seen}), then the context;</li>
 *   <li>the suggestions of {@code .aisdlc/local/retro/<f>.json} ({@link RetroService#readReport}), those that rest only
 *       on the model's memory last, as the report lists them;</li>
 *   <li>the runs so far, from the state's {@code retro} block.</li>
 * </ul>
 * Plain records, so the template shows each text with {@code th:text} and nothing else.
 *
 * @param repoId      the repo's URL ID
 * @param feature     the feature
 * @param mode        its mode
 * @param stage       its stage number (13 once a full or quick feature is complete)
 * @param stageTitle  the stage's display title
 * @param complete    true when the feature is complete
 * @param reachable   true when the retro may run: from stage 12 in modes full and quick, once complete in mode
 *                    understand ({@link RetroService#reachable}); the page then offers <b>Run again</b>
 * @param atStage     true at stage 12 itself: the retro is the stage's own step, as <b>Run</b> on the timeline runs it
 * @param notYet      why the retro cannot run yet, or null
 * @param moving      true while a step runs: <b>Run again</b> is refused until it settles
 * @param hasRetro    true once a retro agent run was recorded, or suggestions were
 * @param summary     the evidence in one line ("2 signals (1 new), 1 context item"), or null when it could not be read
 * @param signals     the signals, in the jar's order
 * @param context     the context items
 * @param suggestions the suggestions, those from the model's memory last
 * @param fromMemory  how many suggestions rest only on the model's memory
 * @param report      the report for people ({@code .aisdlc/local/retro/<f>.md}), or null
 * @param updatedAt   when the report was last written, or null
 * @param runs        the retro agent runs, oldest first
 * @param readProblem why the evidence could not be gathered, or null
 * @param resultText  the sentence of the result code, or null
 * @param error       a refusal's one-line message, or null
 */
public record RetroPage(String repoId, String feature, String mode, int stage, String stageTitle, boolean complete,
                        boolean reachable, boolean atStage, String notYet, boolean moving, boolean hasRetro,
                        String summary, List<Item> signals, List<Item> context, List<SuggestionRow> suggestions,
                        int fromMemory, String report, String updatedAt, List<RunRow> runs, String readProblem,
                        String resultText, String error) {

    /** The mark of a suggestion that rests only on the model's memory, as the report writes it (design 14.8). */
    public static final String MEMORY_MARK = RetroService.MEMORY_MARK;

    /**
     * One item of the evidence: a signal or a context item. {@code fresh} is true for a signal whose key no reported retro
     * run saw (it would start a run); always false for context, which never starts one.
     */
    public record Item(String key, String kind, List<String> skills, String text, boolean fresh) {
    }

    /**
     * One suggestion, as the report keeps it. {@code source} and {@code owner} are the skill's, which the jar added; a
     * missing skill ({@code new:<id>}) has neither.
     */
    public record SuggestionRow(String id, String skill, String source, String owner, String kind, List<String> evidence,
                                String proposed, String confidence, boolean fromMemory, String at, String step) {

        /** {@code Out of date}: the kind in words. */
        public String kindText() {
            String k = kind == null || kind.isBlank() ? "" : kind.replace('-', ' ');
            return k.isEmpty() ? "" : Character.toUpperCase(k.charAt(0)) + k.substring(1);
        }

        /** {@code High}. */
        public String confidenceText() {
            return confidence == null || confidence.isBlank() ? "Not said"
                    : Character.toUpperCase(confidence.charAt(0)) + confidence.substring(1);
        }

        /** True for a skill that is missing ({@code new:<id>}). */
        public boolean newSkill() {
            return skill != null && skill.startsWith(RetroService.NEW);
        }

        /** Where the PR goes, in words: the source, or for a missing skill, the team kit's owner. */
        public String sourceText() {
            if (newSkill()) {
                return "a new skill: the team kit's owner decides where it goes";
            }
            return source == null ? "not known" : source;
        }

        public String ownerText() {
            return newSkill() ? "the team kit's owner" : owner == null ? "not named" : owner;
        }
    }

    /** One retro agent run: its step, when it was issued and reported, its signals and the suggestions it recorded. */
    public record RunRow(String step, String issuedAt, String reportedAt, int signals, int newSignals,
                         Integer suggestions) {

        public boolean reported() {
            return reportedAt != null;
        }
    }

    /** The screen's data. */
    public static RetroPage build(String repoId, String feature, Engine engine, boolean moving, String resultText,
                                  String error) {
        FeatureState s = engine.store().read(feature);
        boolean complete = Engine.isComplete(s);
        boolean reachable = RetroService.reachable(s);
        boolean understand = FeatureState.MODE_UNDERSTAND.equals(s.mode);
        boolean atStage = !understand && s.stage == Stages.RETRO;
        String stageTitle = complete ? "complete" : TimelineModel.stageName(s.stage);
        List<String> seen = s.retro == null ? List.of() : s.retro.seen;

        List<Item> signals = new ArrayList<>();
        List<Item> context = new ArrayList<>();
        String summary = null;
        String problem = null;
        try {
            RetroEvidence.Gathered g = new RetroEvidence(engine).gather(feature);
            Set<String> was = new LinkedHashSet<>(seen);
            for (RetroEvidence.Item i : g.signals()) {
                signals.add(new Item(i.key(), i.kind(), i.skills(), i.text(), !was.contains(i.key())));
            }
            for (RetroEvidence.Item i : g.context()) {
                context.add(new Item(i.key(), i.kind(), i.skills(), i.text(), false));
            }
            summary = g.summary(seen);
        } catch (RuntimeException e) {
            problem = "The evidence could not be gathered: " + FeatureAccess.oneLine(e.getMessage());
        }

        RetroService.ReportFile r = new RetroService(engine).readReport(feature);
        List<SuggestionRow> ordered = new ArrayList<>();
        for (boolean memory : new boolean[] {false, true}) {
            for (RetroService.Suggestion x : r.suggestions) {
                if (x.fromMemory == memory) {
                    ordered.add(new SuggestionRow(x.id, x.skill, x.source, x.owner, x.kind,
                            x.evidence == null ? List.of() : List.copyOf(x.evidence), x.proposed, x.confidence,
                            x.fromMemory, x.at, x.step));
                }
            }
        }
        int fromMemory = (int) ordered.stream().filter(SuggestionRow::fromMemory).count();

        List<RunRow> runs = new ArrayList<>();
        if (s.retro != null) {
            for (FeatureState.RetroRun x : s.retro.runs) {
                runs.add(new RunRow(x.step, x.issuedAt, x.reportedAt, x.signals, x.newSignals, x.suggestions));
            }
        }
        String report = s.retro == null ? null : s.retro.report;
        boolean hasRetro = !runs.isEmpty() || report != null || !ordered.isEmpty();

        return new RetroPage(repoId, feature, s.mode, s.stage, stageTitle, complete, reachable, atStage,
                reachable ? null : notYet(s), moving, hasRetro, summary, List.copyOf(signals), List.copyOf(context),
                List.copyOf(ordered), fromMemory, report, ordered.isEmpty() && report == null ? null : r.updatedAt,
                List.copyOf(runs), problem, resultText, error);
    }

    /** Why the retro cannot run yet, in words. */
    static String notYet(FeatureState s) {
        if (FeatureState.MODE_UNDERSTAND.equals(s.mode)) {
            return "In mode understand the retro runs on request, once the feature is complete (after stage 5). This "
                    + "feature is at stage " + s.stage + ".";
        }
        return "The retro comes at stage " + Stages.RETRO + ", after finish. This feature is at stage " + s.stage + " ("
                + TimelineModel.stageName(s.stage) + ").";
    }
}
