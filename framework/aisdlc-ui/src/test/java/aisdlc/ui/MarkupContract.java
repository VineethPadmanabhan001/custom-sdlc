package aisdlc.ui;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The markup contract (UI redesign plan, step 0): what the UI's scripts ({@code static/*.js}) and the laptop UI run
 * ({@code framework/evals/ui/Invoke-UiRun.ps1}) read from the pages, as {@code src/test/resources/markup-contract.txt}
 * lists it. {@link PageCollector} checks it against the pages a screen's tests render; {@code MarkupContractTest} keeps it
 * in step with the scripts. The file's head says what each field means.
 */
public final class MarkupContract {

    private static final Path BASE = Path.of(System.getProperty("basedir", "."));

    /** The contract. */
    public static final Path FILE = BASE.resolve("src/test/resources/markup-contract.txt");

    /** The UI's own scripts. */
    public static final Path STATIC = BASE.resolve("src/main/resources/static");

    /** The laptop UI run, which drives the screens by their markup. */
    public static final Path UI_RUN = BASE.resolve("../evals/ui/Invoke-UiRun.ps1").toAbsolutePath().normalize();

    public static final Set<String> PAGES = Set.of("any", "feature", "timeline", "live", "live-agent", "terminal",
            "questions", "review", "pr", "retro", "home", "stopped", "none");
    public static final Set<String> READERS = Set.of("app.js", "live.js", "review.js", "ui-run");
    public static final Set<String> KINDS = Set.of("id", "attr", "selector", "regex", "composed", "form", "field", "piece");

    private static final Pattern LINE = Pattern.compile("^(\\S+)\\s+(\\S+)\\s+(\\S+)\\s+(.+?)\\s*$");
    private static final Pattern FORM = Pattern.compile("(?is)<form\\b([^>]*)>");
    private static final Pattern ATTRIBUTE = Pattern.compile("([a-zA-Z][\\w:-]*)=\"([^\"]*)\"");
    private static final Pattern SELECTOR = Pattern.compile("^([a-z][a-z0-9]*)?(?:\\.([\\w-]+))?(?:\\[([\\w-]+)(?:=\"([^\"]*)\")?\\])?$");

    private MarkupContract() {
    }

    /**
     * One hook: where it is read, who reads it, and what it is.
     *
     * @param line   its line in the file
     * @param page   the screen it is read from, or {@code none}
     * @param reader the script that reads it
     * @param kind   how it is matched (the file's head)
     * @param value  the name, selector, pattern or form
     */
    public record Entry(int line, String page, String reader, String kind, String value) {

        /** True when the page has it. A {@code piece} is never looked for on a page. */
        public boolean foundIn(String html) {
            return switch (kind) {
                case "id" -> Pattern.compile("\\sid=\"" + Pattern.quote(value) + "\"").matcher(html).find();
                case "attr" -> Pattern.compile("\\s" + Pattern.quote(value) + "(?:=|[\\s/>])").matcher(html).find();
                case "selector" -> selector(value).matcher(html).find();
                case "regex", "composed" -> Pattern.compile(value).matcher(html).find();
                case "field" -> Pattern.compile("(?is)<(?:input|textarea|select)\\b[^>]*\\sname=\"" + Pattern.quote(value)
                        + "\"").matcher(html).find();
                case "form" -> hasForm(html);
                default -> false;
            };
        }

        private boolean hasForm(String html) {
            String[] parts = value.split("\\s+");
            Pattern action = Pattern.compile(parts[0]);
            Pattern cssClass = parts.length > 1 ? Pattern.compile(parts[1]) : null;
            Matcher m = FORM.matcher(html);
            while (m.find()) {
                Map<String, String> a = attributes(m.group(1));
                if (action.matcher(a.getOrDefault("action", "")).find()
                        && (cssClass == null || cssClass.matcher(a.getOrDefault("class", "")).find())) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public String toString() {
            return "line " + line + ": " + page + " " + reader + " " + kind + " " + value;
        }
    }

    /** Every entry of the file, in its order. */
    public static List<Entry> entries() {
        return parse(read(FILE));
    }

    /** The entries of a text in the file's form; a line it cannot read is refused with its number. */
    public static List<Entry> parse(String text) {
        List<Entry> out = new ArrayList<>();
        String[] lines = text.split("\\R", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            Matcher m = LINE.matcher(line);
            if (!m.matches() || !PAGES.contains(m.group(1)) || !READERS.contains(m.group(2))
                    || !KINDS.contains(m.group(3))) {
                throw new IllegalArgumentException("markup-contract.txt line " + (i + 1) + " cannot be read: " + line);
            }
            Entry e = new Entry(i + 1, m.group(1), m.group(2), m.group(3), m.group(4));
            if ("piece".equals(e.kind()) && !"none".equals(e.page())) {
                throw new IllegalArgumentException("markup-contract.txt line " + (i + 1) + ": a piece has page none");
            }
            if ("selector".equals(e.kind())) {
                selector(e.value());
            }
            if ("regex".equals(e.kind()) || "composed".equals(e.kind()) || "piece".equals(e.kind())) {
                Pattern.compile(e.value());
            }
            out.add(e);
        }
        return out;
    }

    /** The entries of {@code page} that none of {@code htmls} has. */
    public static List<Entry> missing(String page, Collection<String> htmls) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : entries()) {
            if (e.page().equals(page) && htmls.stream().noneMatch(e::foundIn)) {
                out.add(e);
            }
        }
        return out;
    }

    /**
     * A script's selector as a pattern over one start tag: {@code tag}, {@code .class}, {@code tag.class}, {@code [attr]},
     * {@code tag[attr="value"]}, or a tag or class with an attribute.
     */
    public static Pattern selector(String s) {
        Matcher m = SELECTOR.matcher(s);
        if (s.isEmpty() || !m.matches()) {
            throw new IllegalArgumentException("a selector the contract cannot read: " + s);
        }
        String tag = m.group(1);
        StringBuilder p = new StringBuilder("(?is)<").append(tag == null ? "[a-z][a-z0-9]*" : Pattern.quote(tag))
                .append("\\b");
        if (m.group(2) != null) {
            p.append("(?=[^>]*\\sclass=\"(?:[^\"]*\\s)?").append(Pattern.quote(m.group(2))).append("(?:\\s[^\"]*)?\")");
        }
        if (m.group(3) != null) {
            p.append("(?=[^>]*\\s").append(Pattern.quote(m.group(3)));
            p.append(m.group(4) == null ? "(?:=|[\\s/>])" : "=\"" + Pattern.quote(m.group(4)) + "\"");
            p.append(")");
        }
        return Pattern.compile(p.toString());
    }

    /** A tag's attributes, with the entities Thymeleaf writes in values undone. */
    static Map<String, String> attributes(String tag) {
        Map<String, String> out = new LinkedHashMap<>();
        Matcher m = ATTRIBUTE.matcher(tag);
        while (m.find()) {
            out.put(m.group(1), m.group(2).replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<")
                    .replace("&gt;", ">").replace("&amp;", "&"));
        }
        return out;
    }

    static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
