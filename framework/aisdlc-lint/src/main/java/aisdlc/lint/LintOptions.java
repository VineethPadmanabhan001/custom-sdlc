package aisdlc.lint;

import java.nio.file.Path;
import java.util.Set;

/**
 * What {@link KitLinter} needs besides the folder.
 *
 * @param team            lint as a team kit (adds the checks marked "team" in section 15.6)
 * @param maxSkillLines   {@code lint.maxLines.skill}: the limit for a skill file without a budget entry
 * @param maxAgentLines   {@code lint.maxLines.agent}: the limit for an agent file without a budget entry
 * @param platformPlugin  the platform plugin folder, for {@code platform-name-reuse}; null when there is none
 * @param minWritingScore the share of sentences, in percent, that must follow the writing rules (A-29; {@link WritingCheck})
 * @param strict          {@code --strict}: every finding is a failure (a source's own pipeline; slice 2 spec section 8.4)
 * @param knownSkillIds   microskill IDs of the other knowledge sources, so a {@code requires} on one of them resolves
 */
public record LintOptions(boolean team, int maxSkillLines, int maxAgentLines, Path platformPlugin, double minWritingScore,
                          boolean strict, Set<String> knownSkillIds) {

    public LintOptions {
        knownSkillIds = knownSkillIds == null ? Set.of() : Set.copyOf(knownSkillIds);
    }

    /** Not strict, with no other knowledge source. */
    public LintOptions(boolean team, int maxSkillLines, int maxAgentLines, Path platformPlugin, double minWritingScore) {
        this(team, maxSkillLines, maxAgentLines, platformPlugin, minWritingScore, false, Set.of());
    }

    /** With the writing minimum of {@link WritingCheck#DEFAULT_MIN_SCORE}. */
    public LintOptions(boolean team, int maxSkillLines, int maxAgentLines, Path platformPlugin) {
        this(team, maxSkillLines, maxAgentLines, platformPlugin, WritingCheck.DEFAULT_MIN_SCORE);
    }

    public static final int DEFAULT_MAX_SKILL_LINES = 60;
    public static final int DEFAULT_MAX_AGENT_LINES = 250;

    /** Platform plugin or plain plugin folder, with the default limits. */
    public static LintOptions defaults() {
        return new LintOptions(false, DEFAULT_MAX_SKILL_LINES, DEFAULT_MAX_AGENT_LINES, null);
    }

    public LintOptions asTeam(Path platformPlugin) {
        return new LintOptions(true, maxSkillLines, maxAgentLines, platformPlugin, minWritingScore, strict, knownSkillIds);
    }

    /** {@code --strict}: every finding is a failure. */
    public LintOptions withStrict(boolean strict) {
        return new LintOptions(team, maxSkillLines, maxAgentLines, platformPlugin, minWritingScore, strict, knownSkillIds);
    }

    /** The IDs of the other knowledge sources, for {@code requires}. */
    public LintOptions withKnownSkillIds(Set<String> ids) {
        return new LintOptions(team, maxSkillLines, maxAgentLines, platformPlugin, minWritingScore, strict, ids);
    }
}
