package aisdlc.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.ui.MarkupContract.Entry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * The markup contract stays in step with what reads the pages (UI redesign plan, step 0): every hook the UI run and the
 * UI's scripts read is in {@code markup-contract.txt}, every entry there is still read, and every screen in it is checked
 * by a test's {@link PageCollector}.
 */
class MarkupContractTest {

    /** A pattern in the UI run: a single-quoted literal starting with (?is). */
    private static final Pattern UI_RUN_PATTERN = Pattern.compile("'(\\(\\?is\\)(?:[^']|'')*)'");
    /** The action and class patterns the UI run finds its forms by. */
    private static final Pattern FORM_CALL = Pattern.compile("(?m)^.*\\b(?:Find-Forms|Invoke-HumanForm)\\b.*$");
    private static final Pattern QUOTED = Pattern.compile("'([^']*)'");
    private static final Pattern FORM_LITERAL = Pattern.compile("/.*|[a-z]+(?:-[a-z]+)+");
    /** The attributes and fields the UI run reads by name. */
    private static final Pattern UI_RUN_NAME = Pattern.compile(
            "'(data-[a-z-]+)'|\\.Name -eq '([^']+)'|\\.Class -match '([^']+)'");
    /** What a browser script looks up on the page. */
    private static final Pattern SCRIPT_LOOKUP = Pattern.compile(
            "\\b(?:getElementById|setText|getAttribute|querySelector|querySelectorAll|closest)\\('([^']+)'");
    private static final Pattern FIND_BY_ATTR = Pattern.compile("\\bfindByAttr\\([^,]+,\\s*'([^']+)',\\s*'([^']+)'");
    private static final Pattern COLLECTOR = Pattern.compile("new PageCollector\\(([^)]*)\\)");

    private static final List<String> SCRIPTS = List.of("app.js", "live.js", "review.js");

    @Test
    void theFileReadsAndHasNoEntryTwice() {
        List<Entry> entries = MarkupContract.entries();
        assertThat(entries).isNotEmpty();
        Set<String> seen = new HashSet<>();
        for (Entry e : entries) {
            assertThat(seen.add(e.page() + " " + e.reader() + " " + e.kind() + " " + e.value())).as("%s is there twice", e)
                    .isTrue();
        }
    }

    @Test
    void everyPatternFormAndNameTheUiRunReadsIsInTheContract() {
        String script = MarkupContract.read(MarkupContract.UI_RUN);
        String contract = MarkupContract.read(MarkupContract.FILE);
        Set<String> literals = new LinkedHashSet<>();
        Matcher m = UI_RUN_PATTERN.matcher(script);
        while (m.find()) {
            literals.add(m.group(1).replace("''", "'"));
        }
        Matcher calls = FORM_CALL.matcher(script);
        while (calls.find()) {
            Matcher q = QUOTED.matcher(calls.group());
            while (q.find()) {
                if (FORM_LITERAL.matcher(q.group(1)).matches()) {
                    literals.add(q.group(1));
                }
            }
        }
        Matcher names = UI_RUN_NAME.matcher(script);
        while (names.find()) {
            for (int g = 1; g <= 3; g++) {
                if (names.group(g) != null) {
                    literals.add(names.group(g));
                }
            }
        }
        assertThat(literals).as("the UI run's literals").hasSizeGreaterThan(40);
        assertThat(literals.stream().filter(l -> !contract.contains(l)).toList())
                .as("what %s reads from the pages but markup-contract.txt does not list", MarkupContract.UI_RUN)
                .isEmpty();
    }

    @Test
    void everyLookupOfTheBrowserScriptsIsInTheContract() {
        List<Entry> entries = MarkupContract.entries();
        List<String> missing = new ArrayList<>();
        for (String script : SCRIPTS) {
            String js = MarkupContract.read(MarkupContract.STATIC.resolve(script));
            Set<String> lookups = new TreeSet<>();
            Matcher m = SCRIPT_LOOKUP.matcher(js);
            while (m.find()) {
                lookups.add(m.group(1));
            }
            Matcher f = FIND_BY_ATTR.matcher(js);
            while (f.find()) {
                lookups.add(f.group(1));
                lookups.add(f.group(2));
            }
            for (String l : lookups) {
                boolean listed = entries.stream().filter(e -> e.reader().equals(script)).anyMatch(e -> e.value().equals(l)
                        || e.value().equals("[" + l + "]") || (l.endsWith(".") && e.value().startsWith(l)));
                if (!listed) {
                    missing.add(script + ": " + l);
                }
            }
        }
        assertThat(missing).as("what the browser scripts look up but markup-contract.txt does not list").isEmpty();
    }

    @Test
    void everyEntryIsStillReadByItsReader() {
        String script = MarkupContract.read(MarkupContract.UI_RUN);
        Map<String, String> js = Map.of("app.js", MarkupContract.read(MarkupContract.STATIC.resolve("app.js")),
                "live.js", MarkupContract.read(MarkupContract.STATIC.resolve("live.js")),
                "review.js", MarkupContract.read(MarkupContract.STATIC.resolve("review.js")));
        List<Entry> stale = new ArrayList<>();
        for (Entry e : MarkupContract.entries()) {
            if ("composed".equals(e.kind()) || "form".equals(e.kind())) {
                continue; // built at run time: the literal parts are checked the other way
            }
            String source = "ui-run".equals(e.reader()) ? script : js.get(e.reader());
            String quoted = "'" + e.value().replace("'", "''") + "'";
            boolean read = source.contains(quoted) || source.contains("'[" + e.value() + "]'")
                    || dynamicCell(source, e.value());
            if (!read) {
                stale.add(e);
            }
        }
        assertThat(stale).as("entries of markup-contract.txt that their reader no longer reads: remove them").isEmpty();
    }

    /** live.js finds the agent summary's cells as 'td.' + a name. */
    private static boolean dynamicCell(String source, String value) {
        return value.startsWith("td.") && source.contains("'td.' + ") && source.contains("'" + value.substring(3) + "'");
    }

    @Test
    void everyScreenOfTheContractIsCheckedByATest() throws IOException {
        Set<String> covered = new TreeSet<>();
        Path tests = Path.of(System.getProperty("basedir", ".")).resolve("src/test/java");
        try (Stream<Path> s = Files.walk(tests)) {
            for (Path p : s.filter(f -> f.toString().endsWith(".java")).toList()) {
                Matcher m = COLLECTOR.matcher(Files.readString(p));
                while (m.find()) {
                    Matcher q = Pattern.compile("\"([a-z-]+)\"").matcher(m.group(1));
                    while (q.find()) {
                        covered.add(q.group(1));
                    }
                }
            }
        }
        Set<String> pages = new TreeSet<>();
        MarkupContract.entries().stream().map(Entry::page).filter(p -> !"none".equals(p)).forEach(pages::add);
        pages.removeAll(covered);
        assertThat(pages).as("pages of markup-contract.txt that no test's PageCollector checks").isEmpty();
    }

    // ---- the matching itself ----

    @Test
    void aSelectorMatchesOneStartTagWithItsClassAndAttribute() {
        assertThat(MarkupContract.selector("li.rblock").matcher("<li id=\"b-1\" class=\"rblock open\">").find()).isTrue();
        assertThat(MarkupContract.selector("li.rblock").matcher("<li class=\"rblocks\">").find()).isFalse();
        assertThat(MarkupContract.selector("li.rblock").matcher("<div class=\"rblock\">").find()).isFalse();
        assertThat(MarkupContract.selector(".approval").matcher("<div class=\"approval panel\" data-request=\"7\">")
                .find()).isTrue();
        assertThat(MarkupContract.selector("[data-refresh-on-run]").matcher("<main class=\"screen\" data-refresh-on-run>")
                .find()).isTrue();
        assertThat(MarkupContract.selector("input[name=\"confirm\"]").matcher("<input type=\"hidden\" name=\"confirm\">")
                .find()).isTrue();
        assertThat(MarkupContract.selector("input[name=\"confirm\"]").matcher("<input name=\"confirmed\">").find())
                .isFalse();
        assertThatThrownBy(() -> MarkupContract.selector("div > p")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void anIdOrAttributeIsAWholeName() {
        Entry id = new Entry(1, "live", "live.js", "id", "items");
        assertThat(id.foundIn("<ul id=\"items\">")).isTrue();
        assertThat(id.foundIn("<ul data-id=\"items\">")).isFalse();
        assertThat(id.foundIn("<ul id=\"items-2\">")).isFalse();
        Entry attr = new Entry(1, "live", "live.js", "attr", "data-key");
        assertThat(attr.foundIn("<tr data-key=\"3\">")).isTrue();
        assertThat(attr.foundIn("<tr data-keys=\"3\">")).isFalse();
    }

    @Test
    void aFormIsFoundByItsActionAndClassAsTheUiRunFindsIt() {
        Entry next = new Entry(1, "timeline", "ui-run", "form", "/next$ main-next");
        assertThat(next.foundIn("<form class=\"main-next inline\" method=\"post\" action=\"/r/a/f/b/next\">")).isTrue();
        assertThat(next.foundIn("<form class=\"main-run\" action=\"/r/a/f/b/next\">")).isFalse();
        assertThat(next.foundIn("<form class=\"main-next\" action=\"/r/a/f/b/next-x\">")).isFalse();
        Entry field = new Entry(1, "review", "ui-run", "field", "anchor");
        assertThat(field.foundIn("<input type=\"hidden\" name=\"anchor\" value=\"FR-01\">")).isTrue();
        assertThat(field.foundIn("<input type=\"hidden\" name=\"anchors\">")).isFalse();
    }

    @Test
    void aLineItCannotReadIsRefusedWithItsNumber() {
        assertThatThrownBy(() -> MarkupContract.parse("# head\n\ntimeline ui-run guess x\n"))
                .hasMessageContaining("line 3");
        assertThatThrownBy(() -> MarkupContract.parse("timeline ui-run piece x\n")).hasMessageContaining("page none");
        assertThat(MarkupContract.parse("none ui-run piece (?is)<td[^>]*>(.*?)</td>\n")).hasSize(1);
    }
}
