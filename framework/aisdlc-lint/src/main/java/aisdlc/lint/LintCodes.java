package aisdlc.lint;

import java.util.List;

/** The failure codes of {@code lint-kit} (spec section 15.6). */
public final class LintCodes {

    public static final String PLUGIN_JSON = "plugin-json";
    public static final String FRONTMATTER = "frontmatter";
    public static final String NAME_MISMATCH = "name-mismatch";
    public static final String DUPLICATE_NAME = "duplicate-name";
    public static final String AGENT_MODEL = "agent-model";
    public static final String AGENT_INSTRUCTIONS = "agent-instructions";
    public static final String AGENT_WEB_TOOL = "agent-web-tool";
    public static final String AGENT_NOT_BRIEF_LIMITED = "agent-not-brief-limited";
    public static final String SKILL_MODEL_INVOCABLE = "skill-model-invocable";
    public static final String MISSING_FILE = "missing-file";
    public static final String BODY_BUDGET = "body-budget";
    public static final String PLUGIN_HOOKS = "plugin-hooks";
    /** A team kit's plugin holds a file that is not plugin.json, a skill, an agent or their references (review A18). */
    public static final String PLUGIN_CONTENT = "plugin-content";
    public static final String PLATFORM_NAME_REUSE = "platform-name-reuse";
    public static final String TEAM_YAML = "team-yaml";
    /** A-29: an instruction file scores below the minimum of {@link WritingCheck}. */
    public static final String WRITING = "writing";

    /**
     * Slice 2 (DD-31 rule 4, O-110): an instruction file over {@link #INSTRUCTION_LINES} lines. A warning only, so it is
     * not in {@link #ALL}: a conditional standard belongs in a microskill, and the warning names the rule.
     */
    public static final String INSTRUCTIONS_BUDGET = "instructions-budget";

    /** The line count over which {@link #INSTRUCTIONS_BUDGET} warns. */
    public static final int INSTRUCTION_LINES = 150;

    /** The codes that only warn. */
    public static final List<String> WARNINGS = List.of(INSTRUCTIONS_BUDGET);

    /** Every code, in the order of the spec's table. */
    public static final List<String> ALL = List.of(PLUGIN_JSON, FRONTMATTER, NAME_MISMATCH, DUPLICATE_NAME, AGENT_MODEL,
            AGENT_INSTRUCTIONS, AGENT_WEB_TOOL, AGENT_NOT_BRIEF_LIMITED, SKILL_MODEL_INVOCABLE, MISSING_FILE,
            BODY_BUDGET, PLUGIN_HOOKS, PLUGIN_CONTENT, PLATFORM_NAME_REUSE, TEAM_YAML, WRITING);

    private LintCodes() {
    }
}
