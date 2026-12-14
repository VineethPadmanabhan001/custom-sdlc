package aisdlc.knowledge;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Layer 1 of design section 14.4.4: the rules the jar runs itself, so a match cannot be missed (T-1, T-4). Each method
 * gives at most one {@link Match} per skill, in catalogue order. It does not follow {@code requires}: the caller adds
 * the chain with {@link Catalogue#requiresChain}.
 *
 * <ul>
 *   <li>{@link #text}: a skill's ID, its {@code name} and its aliases, each as a whole word or phrase, case ignored,
 *       never as part of a word ({@code s3} does not match {@code s3x}; {@code object storage} matches across a line
 *       break). A letter, a digit and {@code _} are word characters;</li>
 *   <li>{@link #artifacts}: {@code aisdlc-artifacts} against Maven coordinates; a different major version still matches,
 *       and the match carries a {@link Drift};</li>
 *   <li>{@link #task}: {@code aisdlc-when-operations: any} for a task that names operations, and
 *       {@code aisdlc-when-files} against the task's plain paths (a path with {@code *} or {@code ?} proves nothing);</li>
 *   <li>{@link #diff}: {@code aisdlc-when-files} against the changed paths, and {@code aisdlc-when-code} against the
 *       added lines.</li>
 * </ul>
 */
public final class Matcher {

    public static final String BY_NAME = "name";
    public static final String BY_ALIAS = "alias";
    public static final String BY_ARTIFACT = "artifact";
    public static final String BY_OPERATIONS = "operations";
    public static final String BY_FILES = "files";
    public static final String BY_CODE = "code";

    /**
     * One rule match.
     *
     * @param id     the skill's ID
     * @param source the source it came from
     * @param by     what kind of rule matched: {@code name}, {@code alias}, {@code artifact}, {@code operations},
     *               {@code files} or {@code code}
     * @param what   the skill's side: the name, alias, artifact, glob or token that matched ({@code any} for operations)
     * @param where  the input's side: the caller's label for a text, the coordinate, the path or the added line
     * @param drift  for an artifact match whose major version differs from the skill's; else null
     */
    public record Match(String id, String source, String by, String what, String where, Drift drift) { }

    /**
     * The version a build uses differs in its major version from the one a skill was written for (DD-32, T-16).
     *
     * @param artifact the skill's {@code group:artifact}
     * @param major    the major version the skill names
     * @param version  the version found
     */
    public record Drift(String artifact, int major, String version) {
        @Override
        public String toString() {
            return artifact + " is at " + version + ", and the skill was written for major version " + major;
        }
    }

    private static final String WORD = "[\\p{L}\\p{N}_]";
    private static final Pattern LEADING_DIGITS = Pattern.compile("^[vV]?(\\d+)");
    private static final int WHERE_MAX = 120;

    private Matcher() {
    }

    // ---- names and aliases ---------------------------------------------------------------------------------------

    /**
     * Skills whose ID, {@code name} or an alias appears in the text as a whole word or phrase. The earliest occurrence
     * in the text decides what is reported.
     *
     * @param where the caller's label for the text ({@code design.md}, {@code inputs/carrier-api}, {@code TR-03})
     */
    public static List<Match> text(Catalogue catalogue, String text, String where) {
        List<Match> out = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return out;
        }
        for (Catalogue.Entry e : catalogue.skills()) {
            int best = Integer.MAX_VALUE;
            Match found = null;
            Map<String, String> phrases = new LinkedHashMap<>();
            phrases.put(e.id(), BY_NAME);
            if (e.name() != null) {
                phrases.putIfAbsent(e.name(), BY_NAME);
            }
            for (String alias : e.aliases()) {
                phrases.putIfAbsent(alias, BY_ALIAS);
            }
            for (Map.Entry<String, String> p : phrases.entrySet()) {
                int at = indexOfPhrase(text, p.getKey());
                if (at >= 0 && at < best) {
                    best = at;
                    found = new Match(e.id(), e.source(), p.getValue(), p.getKey(), where, null);
                }
            }
            if (found != null) {
                out.add(found);
            }
        }
        return out;
    }

    /** True when the phrase is in the text as a whole word or phrase, case ignored. */
    public static boolean containsPhrase(String text, String phrase) {
        return indexOfPhrase(text, phrase) >= 0;
    }

    /** Where the phrase starts in the text as a whole word or phrase, case ignored; -1 when it is not there. */
    static int indexOfPhrase(String text, String phrase) {
        if (text == null || phrase == null || phrase.isBlank()) {
            return -1;
        }
        java.util.regex.Matcher m = phrasePattern(phrase).matcher(text);
        return m.find() ? m.start() : -1;
    }

    private static Pattern phrasePattern(String phrase) {
        String[] words = phrase.strip().split("\\s+");
        StringBuilder re = new StringBuilder("(?<!" + WORD + ")");
        for (int i = 0; i < words.length; i++) {
            if (i > 0) {
                re.append("\\s+");
            }
            re.append(Pattern.quote(words[i]));
        }
        re.append("(?!" + WORD + ")");
        return Pattern.compile(re.toString(), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    // ---- artifacts -----------------------------------------------------------------------------------------------

    /** {@link #artifacts(Catalogue, List, String)} with each coordinate as its own place. */
    public static List<Match> artifacts(Catalogue catalogue, List<String> coordinates) {
        return artifacts(catalogue, coordinates, null);
    }

    /**
     * Skills whose {@code aisdlc-artifacts} name one of the coordinates ({@code group:artifact} or
     * {@code group:artifact:version}). When the skill names a major version and the coordinate has a version with
     * another major, the match carries a {@link Drift}; a coordinate without a version matches with no drift.
     *
     * @param where the caller's label ({@code pom.xml}, {@code deps map}); the match's {@code where} is
     *              {@code <label>: <coordinate>}, or the coordinate alone when the label is null
     */
    public static List<Match> artifacts(Catalogue catalogue, List<String> coordinates, String where) {
        List<Match> out = new ArrayList<>();
        for (Catalogue.Entry e : catalogue.skills()) {
            Match found = null;
            for (String raw : coordinates) {
                String[] c = raw.strip().split(":");
                if (c.length < 2) {
                    continue;
                }
                String version = c.length >= 3 ? c[c.length - 1] : null;
                for (Microskill.Artifact a : e.artifacts()) {
                    if (!a.group().equals(c[0]) || !a.artifact().equals(c[1])) {
                        continue;
                    }
                    Drift drift = null;
                    Integer foundMajor = majorOf(version);
                    if (a.major() != null && foundMajor != null && !foundMajor.equals(a.major())) {
                        drift = new Drift(a.key(), a.major(), version);
                    }
                    String place = where == null ? raw.strip() : where + ": " + raw.strip();
                    found = new Match(e.id(), e.source(), BY_ARTIFACT, a.toString(), place, drift);
                    break;
                }
                if (found != null) {
                    break;
                }
            }
            if (found != null) {
                out.add(found);
            }
        }
        return out;
    }

    /** The major version of a version text ({@code 2.3.1}, {@code v3}, {@code 1.0-SNAPSHOT}); null when it has none. */
    static Integer majorOf(String version) {
        if (version == null) {
            return null;
        }
        java.util.regex.Matcher m = LEADING_DIGITS.matcher(version.strip());
        if (!m.find()) {
            return null;
        }
        try {
            return Integer.valueOf(m.group(1));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ---- tasks and diffs -----------------------------------------------------------------------------------------

    /**
     * The rules for one task of the plan (design section 14.4.4, T-2, T-3): {@code aisdlc-when-operations: any} when the
     * task names contract operations, and {@code aisdlc-when-files} against the task's plain paths. A path with
     * {@code *} or {@code ?} is skipped: a glob in the plan proves nothing against a glob in a skill.
     */
    public static List<Match> task(Catalogue catalogue, boolean namesOperations, List<String> plainPaths) {
        List<Match> out = new ArrayList<>();
        List<String> paths = plainPaths.stream().filter(p -> p != null && !isGlob(p)).map(Matcher::normalizePath).toList();
        for (Catalogue.Entry e : catalogue.skills()) {
            if (namesOperations && e.whenOperations()) {
                out.add(new Match(e.id(), e.source(), BY_OPERATIONS, "any", "Operations", null));
                continue;
            }
            Match m = files(e, paths);
            if (m != null) {
                out.add(m);
            }
        }
        return out;
    }

    /**
     * The rules for a task's real diff (layer 4): {@code aisdlc-when-files} against the changed paths, then
     * {@code aisdlc-when-code} against the added lines. A code token matches as a whole token, with its case.
     */
    public static List<Match> diff(Catalogue catalogue, List<String> changedPaths, List<String> addedLines) {
        List<Match> out = new ArrayList<>();
        List<String> paths = changedPaths.stream().filter(p -> p != null && !p.isBlank()).map(Matcher::normalizePath).toList();
        for (Catalogue.Entry e : catalogue.skills()) {
            Match m = files(e, paths);
            if (m == null) {
                m = code(e, addedLines);
            }
            if (m != null) {
                out.add(m);
            }
        }
        return out;
    }

    private static Match files(Catalogue.Entry e, List<String> paths) {
        for (String glob : e.whenFiles()) {
            Pattern p = globPattern(glob);
            boolean nameOnly = !glob.contains("/");
            for (String path : paths) {
                String subject = nameOnly ? path.substring(path.lastIndexOf('/') + 1) : path;
                if (p.matcher(subject).matches()) {
                    return new Match(e.id(), e.source(), BY_FILES, glob, path, null);
                }
            }
        }
        return null;
    }

    private static Match code(Catalogue.Entry e, List<String> lines) {
        for (String token : e.whenCode()) {
            if (token.isBlank()) {
                continue;
            }
            Pattern p = tokenPattern(token.strip());
            for (String line : lines) {
                if (line != null && p.matcher(line).find()) {
                    String shown = line.strip();
                    if (shown.length() > WHERE_MAX) {
                        shown = shown.substring(0, WHERE_MAX) + "...";
                    }
                    return new Match(e.id(), e.source(), BY_CODE, token.strip(), "added line: " + shown, null);
                }
            }
        }
        return null;
    }

    /** A code token as a whole token: no word character right before it (unless it starts with one that is not) or after it. */
    private static Pattern tokenPattern(String token) {
        String before = Character.isLetterOrDigit(token.charAt(0)) || token.charAt(0) == '_' ? "(?<!" + WORD + ")" : "";
        char last = token.charAt(token.length() - 1);
        String after = Character.isLetterOrDigit(last) || last == '_' ? "(?!" + WORD + ")" : "";
        return Pattern.compile(before + Pattern.quote(token) + after);
    }

    /** True when the path holds {@code *} or {@code ?}, so it is a pattern, not a path. */
    public static boolean isGlob(String path) {
        return path.indexOf('*') >= 0 || path.indexOf('?') >= 0;
    }

    /** True when the plain path matches the glob, as {@code aisdlc-when-files} does. */
    public static boolean globMatches(String glob, String path) {
        String p = normalizePath(path);
        String subject = glob.contains("/") ? p : p.substring(p.lastIndexOf('/') + 1);
        return globPattern(glob).matcher(subject).matches();
    }

    private static String normalizePath(String path) {
        String p = path.strip().replace('\\', '/');
        while (p.startsWith("./")) {
            p = p.substring(2);
        }
        while (p.startsWith("/")) {
            p = p.substring(1);
        }
        return p;
    }

    /**
     * A glob as a pattern, case ignored: {@code **}{@code /} is any folders (none included), {@code **} anything,
     * {@code *} anything but {@code /}, {@code ?} one character but {@code /}, {@code {a,b}} either, {@code [abc]} one of.
     * A glob without {@code /} is matched against the file name alone (at any depth).
     */
    static Pattern globPattern(String glob) {
        String g = normalizePath(glob);
        StringBuilder re = new StringBuilder();
        int braces = 0;
        for (int i = 0; i < g.length(); i++) {
            char c = g.charAt(i);
            switch (c) {
                case '*' -> {
                    if (i + 1 < g.length() && g.charAt(i + 1) == '*') {
                        if (i + 2 < g.length() && g.charAt(i + 2) == '/') {
                            re.append("(?:.*/)?");
                            i += 2;
                        } else {
                            re.append(".*");
                            i += 1;
                        }
                    } else {
                        re.append("[^/]*");
                    }
                }
                case '?' -> re.append("[^/]");
                case '{' -> {
                    braces++;
                    re.append("(?:");
                }
                case '}' -> {
                    if (braces > 0) {
                        braces--;
                        re.append(')');
                    } else {
                        re.append("\\}");
                    }
                }
                case ',' -> re.append(braces > 0 ? "|" : ",");
                case '[' -> {
                    int end = g.indexOf(']', i + 1);
                    if (end < 0) {
                        re.append("\\[");
                    } else {
                        String set = g.substring(i + 1, end);
                        if (set.startsWith("!")) {
                            set = "^" + set.substring(1);
                        }
                        re.append('[').append(set.replace("\\", "\\\\")).append(']');
                        i = end;
                    }
                }
                default -> re.append(Pattern.quote(String.valueOf(c)));
            }
        }
        while (braces-- > 0) {
            re.append(')');
        }
        return Pattern.compile(re.toString(), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }
}
