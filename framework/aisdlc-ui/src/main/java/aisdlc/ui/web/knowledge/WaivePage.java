package aisdlc.ui.web.knowledge;

import aisdlc.engine.Engine;
import aisdlc.engine.KnowledgeLayers;
import aisdlc.knowledge.Microskill;
import aisdlc.ui.web.stages.Confirmation.Fact;
import java.util.ArrayList;
import java.util.List;

/**
 * The page of a <b>Waive</b> (slice 2, 8.7; DD-28): the confirmation of a waiver posted without JavaScript, and the page
 * a refused waiver shows (status 422) with its one-line message and the reason as it was typed. Plain text only: the
 * template shows each part with {@code th:text} or {@code th:value}.
 *
 * @param repoId    the repo's URL ID
 * @param feature   the feature
 * @param id        the skill's ID, as posted
 * @param task      the task the waiver is for, or null for the whole feature
 * @param rule      the {@code Must} rule ({@code M2}), or null for the whole skill
 * @param reason    the reason, as typed
 * @param back      the page the form came from ({@code clarifications}, {@code plan}, {@code progress} or {@code review})
 * @param backPath  that page's path under the feature
 * @param backLabel that page's name, for the link back
 * @param question  the question
 * @param facts     the rule's text, its owner and what the waiver does
 * @param error     the refusal's one-line message, or null on the confirmation
 */
public record WaivePage(String repoId, String feature, String id, String task, String rule, String reason, String back,
                        String backPath, String backLabel, String question, List<Fact> facts, String error) {

    /** What the waiver covers, as one question. */
    static String question(String id, String task, String rule) {
        String what = rule != null ? "rule " + rule + " of " + id : id;
        return "Waive " + what + (task != null ? " for task " + task : " for the whole feature") + "?";
    }

    /** The rule or the knowledge in its own words, who owns it, and what the waiver does. */
    static List<Fact> facts(Engine engine, String id, String task, String rule) {
        List<Fact> out = new ArrayList<>();
        Microskill skill = null;
        try {
            skill = new KnowledgeLayers(engine).catalogue().skill(id).orElse(null);
        } catch (RuntimeException e) {
            // knowledge that cannot be read leaves its own words out
        }
        if (skill != null) {
            String text = null;
            if (rule != null) {
                for (Microskill.Rule r : skill.must()) {
                    if (rule.equals(r.id())) {
                        text = r.text();
                    }
                }
            }
            if (text != null) {
                out.add(new Fact("The rule", text));
            } else if (rule == null && skill.description() != null) {
                out.add(new Fact("What it covers", skill.description()));
            }
            if (skill.owner() != null) {
                out.add(new Fact("Owner", skill.owner()));
            }
        }
        out.add(new Fact("What happens", (rule != null
                ? "The open review findings that cite this rule are closed, so they no longer block."
                : task != null ? "It leaves the brief of task " + task + "." : "It leaves the briefs of this feature.")
                + " The waiver and your reason go into the record and the pull request. Other features are not affected."));
        return List.copyOf(out);
    }
}
