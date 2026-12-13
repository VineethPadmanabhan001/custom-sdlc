package aisdlc.engine;

import aisdlc.core.AisdlcException;
import java.util.regex.Pattern;

/**
 * The one sentence that hands an {@code agent} answer's brief to its agent (slice 1c, section 6.2; O-69). The UI's stage
 * runner sends it as the session's prompt; the CLI's driver gives the subagent the same words, because
 * {@code platform/plugin/skills/references/drive.md} holds this sentence. So both front ends hand over the same text.
 */
public final class HandOff {

    /** Where the brief's path goes in {@link #SENTENCE}. */
    public static final String BRIEF = "<brief>";

    /** The sentence, as {@code drive.md} writes it. */
    public static final String SENTENCE = "Read the brief file at " + BRIEF + " and follow it.";

    private static final String BEFORE = SENTENCE.substring(0, SENTENCE.indexOf(BRIEF));
    private static final String AFTER = SENTENCE.substring(SENTENCE.indexOf(BRIEF) + BRIEF.length());
    private static final Pattern DRIVE_LETTER = Pattern.compile("^[A-Za-z]:.*");

    private HandOff() {
    }

    /**
     * The prompt for an {@code agent} answer: {@link #SENTENCE} with the brief's path ({@code answer.agent.brief}, relative
     * to the repo root, as the engine gives it).
     *
     * @throws AisdlcException (internal) when the path is blank, absolute, leaves the repo or holds a line break
     */
    public static String prompt(String briefPath) {
        return BEFORE + check(briefPath) + AFTER;
    }

    /** The brief path in a prompt {@link #prompt} made, or null for any other text. For fakes that play an agent. */
    public static String briefOf(String prompt) {
        if (prompt == null || !prompt.startsWith(BEFORE) || !prompt.endsWith(AFTER)
                || prompt.length() <= BEFORE.length() + AFTER.length()) {
            return null;
        }
        return prompt.substring(BEFORE.length(), prompt.length() - AFTER.length());
    }

    private static String check(String path) {
        if (path == null || path.isBlank()) {
            throw AisdlcException.internal("a hand-off needs the brief's path");
        }
        if (path.chars().anyMatch(Character::isISOControl)) {
            throw AisdlcException.internal("a brief path must be one line: " + path.strip());
        }
        String slashed = path.replace('\\', '/');
        if (slashed.startsWith("/") || DRIVE_LETTER.matcher(slashed).matches()) {
            throw AisdlcException.internal("a brief path must be relative to the repo root: " + path);
        }
        for (String part : slashed.split("/")) {
            if (part.equals("..")) {
                throw AisdlcException.internal("a brief path must stay inside the repo: " + path);
            }
        }
        return path;
    }
}
