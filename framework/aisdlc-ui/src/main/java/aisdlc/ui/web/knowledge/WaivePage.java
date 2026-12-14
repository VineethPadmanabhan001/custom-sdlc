package aisdlc.ui.web.knowledge;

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
 * @param back      the page the form came from ({@code clarifications}, {@code plan} or {@code progress})
 * @param backPath  that page's path under the feature
 * @param backLabel that page's name, for the link back
 * @param question  what the waiver does, as a question
 * @param error     the refusal's one-line message, or null on the confirmation
 */
public record WaivePage(String repoId, String feature, String id, String task, String rule, String reason, String back,
                        String backPath, String backLabel, String question, String error) {

    /** What the waiver covers and what it does, as one question. */
    static String question(String id, String task, String rule) {
        String what = rule != null ? "rule " + rule + " of " + id : id;
        String where = task != null ? " for task " + task : " for the whole feature";
        String does = rule != null
                ? " The open review findings that cite the rule are closed, and your reason is recorded."
                : " The skill leaves the briefs this covers, and your reason is recorded.";
        return "Waive " + what + where + "?" + does;
    }
}
