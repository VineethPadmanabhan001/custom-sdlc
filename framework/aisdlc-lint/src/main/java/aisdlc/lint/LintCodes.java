package aisdlc.lint;

import aisdlc.knowledge.KnowledgeCodes;
import java.util.ArrayList;
import java.util.List;

/**
 * The codes of {@code lint-kit} (spec section 15.6): the kit's own failure codes ({@link #ALL}), its warning-only codes
 * ({@link #WARNINGS}), and from slice 2 the knowledge codes in their three groups (slice 2 spec section 8.4, O-111).
 */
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

    // ---- slice 2: the knowledge base (DD-28, design section 14.4.7; slice 2 spec section 8.4, O-111) ----

    /** Safety: a file under {@code knowledge/} that is not {@code md}, {@code txt}, {@code json}, {@code yaml}, {@code yml} or {@code csv}, or a link. */
    public static final String KNOWLEDGE_FILE_TYPE = KnowledgeCodes.FILE_TYPE;
    /** Safety: a script, a hook or an MCP server configuration under {@code knowledge/}. */
    public static final String KNOWLEDGE_SCRIPT = KnowledgeCodes.SCRIPT;
    /** Structure: a missing or misnamed fixed section, or front matter that cannot be used. */
    public static final String KNOWLEDGE_SECTION = KnowledgeCodes.SECTION;
    /** Structure: the ID's form, or the ID, the {@code name} and the folder disagree. */
    public static final String KNOWLEDGE_ID = KnowledgeCodes.ID;
    /** Structure: the same ID twice. */
    public static final String KNOWLEDGE_DUPLICATE = KnowledgeCodes.DUPLICATE;
    /** Structure: a {@code requires} entry that names no skill. */
    public static final String KNOWLEDGE_REQUIRES = KnowledgeCodes.REQUIRES;
    /** Structure: a {@code requires} cycle. */
    public static final String KNOWLEDGE_CYCLE = KnowledgeCodes.CYCLE;
    /** Structure: a {@code Mn.} rule without its {@code Mn:} check line. */
    public static final String KNOWLEDGE_MUST_CHECK = KnowledgeCodes.MUST_CHECK;
    /** Quality: a size cap (Use when 3 lines, Questions 8, Must 12 rules, the file 100 lines). */
    public static final String KNOWLEDGE_SIZE = KnowledgeCodes.SIZE;
    /** Quality: an alias that is one everyday word. */
    public static final String KNOWLEDGE_ALIAS = KnowledgeCodes.ALIAS;

    /**
     * Fail without {@code --strict}: for a team kit as the kit's other safety rules (setup stops, update keeps the old
     * tag); install decides what a further source does with them.
     */
    public static final List<String> KNOWLEDGE_SAFETY = KnowledgeCodes.SAFETY;
    /** Warn without {@code --strict}: the catalogue leaves the skill, and every skill that requires it, out. */
    public static final List<String> KNOWLEDGE_STRUCTURE = KnowledgeCodes.STRUCTURE;
    /**
     * Warn without {@code --strict}; the skill is used. {@link #WRITING} is in this group for a file under
     * {@code knowledge/}, and stays a failure for the kit's own files.
     */
    public static final List<String> KNOWLEDGE_QUALITY = List.of(KNOWLEDGE_SIZE, KNOWLEDGE_ALIAS, WRITING);

    /** Every knowledge code: safety, structure, quality. */
    public static final List<String> KNOWLEDGE;

    static {
        List<String> all = new ArrayList<>(KNOWLEDGE_SAFETY);
        all.addAll(KNOWLEDGE_STRUCTURE);
        all.addAll(KNOWLEDGE_QUALITY);
        KNOWLEDGE = List.copyOf(all);
    }

    private LintCodes() {
    }
}
