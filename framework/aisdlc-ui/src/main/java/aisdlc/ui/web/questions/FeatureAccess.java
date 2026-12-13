package aisdlc.ui.web.questions;

import aisdlc.core.Feature;
import aisdlc.engine.Engine;
import aisdlc.ui.NotFoundException;
import aisdlc.ui.RepoRegistry;
import aisdlc.ui.UiEngines;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * What the four screens of WP35 (Q&amp;A, decisions, progress, PR panel) share: a URL's repo and feature checked and turned
 * into an engine, the one-line form of a refusal, and the fixed sentence of a result code.
 */
public final class FeatureAccess {

    /** The longest refusal message shown, in characters. */
    static final int MAX_MESSAGE = 500;

    private static final Pattern WHITE = Pattern.compile("\\s+");

    private FeatureAccess() {
    }

    /**
     * The repo and feature of a URL, checked.
     *
     * @param repoId  the repo's URL ID (12 hex characters)
     * @param feature the feature's name
     * @param engine  the repo's engine (stable jar, as 9.3 says), built for this request
     */
    public record Target(String repoId, String feature, Engine engine) {

        /** {@code /r/<repo>/f/<feature>}: both parts are checked, so the path holds nothing from a user. */
        public String base() {
            return "/r/" + repoId + "/f/" + feature;
        }
    }

    /**
     * Checks the URL's repo ID and feature name and builds the repo's engine.
     *
     * @throws NotFoundException (404) for an unknown repo, a bad feature name, or a feature that was not started
     */
    public static Target resolve(RepoRegistry repos, UiEngines engines, String repoId, String feature) {
        RepoRegistry.Repo repo = repos.require(repoId);
        if (!Feature.isValid(feature)) {
            throw new NotFoundException("'" + feature + "' is not a feature name");
        }
        Engine engine = engines.forRepo(repo.root());
        if (!engine.store().exists(feature)) {
            throw new NotFoundException("feature " + feature + " is not started in " + repo.path());
        }
        return new Target(repo.id(), feature, engine);
    }

    /** A refusal's message on one line (runs of white space become one space), cut at {@value #MAX_MESSAGE} characters. */
    public static String oneLine(String message) {
        if (message == null || message.isBlank()) {
            return "The request was refused.";
        }
        String line = WHITE.matcher(message.strip()).replaceAll(" ");
        return line.length() <= MAX_MESSAGE ? line : line.substring(0, MAX_MESSAGE - 3) + "...";
    }

    /** The fixed sentence of a result code, or null for a code the screen does not know (it is ignored). */
    public static String sentence(Map<String, String> known, String code) {
        return code == null ? null : known.get(code);
    }

    /** Null for a null or blank value, else the value as sent. */
    public static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    /** The address a POST of a screen redirects to: its own page with {@code ?result=<code>}. The code is fixed. */
    public static String redirect(Target t, String page, String code) {
        return "redirect:" + t.base() + page + "?result=" + code;
    }

    /** What a screen shows to ask before a human-only button runs a jar command (6.7). */
    public record Confirmation(String title, String question, String action, Map<String, String> fields, String cancel) {
    }
}
