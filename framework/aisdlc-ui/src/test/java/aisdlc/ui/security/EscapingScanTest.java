package aisdlc.ui.security;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.TextFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Section 1, "Text from agents and documents is escaped", as scans of the UI's own files. They read the whole folders, so
 * the screens' templates and scripts (WP34 to WP36) are covered as they are added.
 * <ul>
 *   <li>Templates ({@code src/main/resources/templates}): no {@code th:utext}, in either attribute form, and no unescaped
 *       inline {@code [( ... )]}.</li>
 *   <li>Scripts ({@code src/main/resources/static}): none of {@code innerHTML}, {@code outerHTML},
 *       {@code insertAdjacentHTML}, {@code document.write}, {@code eval}, {@code new Function}; nor the other ways to
 *       parse text as HTML ({@code createContextualFragment}, {@code DOMParser}, {@code srcdoc}).</li>
 *   <li>Templates hold no inline script, event-handler attribute, style attribute or {@code javascript:} address: the
 *       Content-Security-Policy (8.4) would block them in the browser.</li>
 * </ul>
 */
class EscapingScanTest {

    private static final Path MAIN = Path.of(System.getProperty("basedir", ".")).resolve("src/main/resources");
    private static final Path TEMPLATES = MAIN.resolve("templates");
    private static final Path STATIC = MAIN.resolve("static");

    private static final List<Pattern> TEMPLATE_FORBIDDEN = List.of(
            Pattern.compile("th:utext"),
            Pattern.compile("data-th-utext"),
            Pattern.compile("\\[\\("));

    private static final List<Pattern> SCRIPT_FORBIDDEN = List.of(
            Pattern.compile("innerHTML"),
            Pattern.compile("outerHTML"),
            Pattern.compile("insertAdjacentHTML"),
            Pattern.compile("document\\s*\\.\\s*write"),
            Pattern.compile("\\beval\\b"),
            Pattern.compile("\\bnew\\s+Function\\b"),
            Pattern.compile("\\bFunction\\s*\\("),
            Pattern.compile("createContextualFragment"),
            Pattern.compile("DOMParser"),
            Pattern.compile("srcdoc"));

    private static final List<Pattern> TEMPLATE_INLINE = List.of(
            Pattern.compile("<script(?![^>]*\\bsrc\\s*=)[^>]*>", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\s(?:th:|data-th-)?on[a-z]+\\s*=", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\s(?:th:|data-th-)?style\\s*=", Pattern.CASE_INSENSITIVE),
            Pattern.compile("<style", Pattern.CASE_INSENSITIVE),
            Pattern.compile("javascript:", Pattern.CASE_INSENSITIVE),
            Pattern.compile("th:inline", Pattern.CASE_INSENSITIVE));

    private static final Pattern HTML_COMMENT = Pattern.compile("<!--.*?-->", Pattern.DOTALL);

    private static List<Path> files(Path root, String suffix) throws IOException {
        assertThat(root).as("the folder %s", root).isDirectory();
        try (Stream<Path> s = Files.walk(root)) {
            return s.filter(Files::isRegularFile).filter(p -> p.getFileName().toString().endsWith(suffix)).sorted()
                    .toList();
        }
    }

    private static List<String> findings(List<Path> files, List<Pattern> forbidden, boolean skipComments) {
        List<String> found = new ArrayList<>();
        for (Path f : files) {
            String text = TextFiles.read(f);
            if (skipComments) {
                text = HTML_COMMENT.matcher(text).replaceAll(" ");
            }
            for (Pattern p : forbidden) {
                Matcher m = p.matcher(text);
                while (m.find()) {
                    found.add(MAIN.relativize(f) + ": " + m.group());
                }
            }
        }
        return found;
    }

    @Test
    void noTemplateUsesUnescapedText() throws IOException {
        List<Path> templates = files(TEMPLATES, ".html");
        assertThat(templates).extracting(p -> TEMPLATES.relativize(p).toString().replace('\\', '/'))
                .contains("layout.html", "error/401.html", "error/4xx.html", "error/5xx.html");
        // comments count too: a commented-out th:utext is one edit from live
        assertThat(findings(templates, TEMPLATE_FORBIDDEN, false)).isEmpty();
    }

    @Test
    void noScriptInsertsHtmlOrRunsText() throws IOException {
        List<Path> scripts = files(STATIC, ".js");
        assertThat(scripts).extracting(p -> p.getFileName().toString()).contains("app.js");
        assertThat(findings(scripts, SCRIPT_FORBIDDEN, false)).isEmpty();
    }

    /**
     * An icon file under {@code static/} (UI redesign, step 1) is drawing only: no script, no event handler, no style
     * element or attribute (the CSP allows neither), no foreign content and no {@code javascript:} address. None exists
     * yet; the scan is in place before the first one.
     */
    @Test
    void iconFilesAreDrawingOnly() throws IOException {
        List<Pattern> forbidden = List.of(
                Pattern.compile("<script", Pattern.CASE_INSENSITIVE),
                Pattern.compile("\\son[a-z]+\\s*=", Pattern.CASE_INSENSITIVE),
                Pattern.compile("<style", Pattern.CASE_INSENSITIVE),
                Pattern.compile("\\sstyle\\s*=", Pattern.CASE_INSENSITIVE),
                Pattern.compile("<foreignObject", Pattern.CASE_INSENSITIVE),
                Pattern.compile("javascript:", Pattern.CASE_INSENSITIVE));
        assertThat(findings(files(STATIC, ".svg"), forbidden, false)).isEmpty();
        assertThat(forbidden.get(1).matcher("<svg onload=\"x()\">").find()).isTrue();
        assertThat(forbidden.get(3).matcher("<path style=\"fill:red\"/>").find()).isTrue();
        assertThat(forbidden.get(3).matcher("<path stroke-linecap=\"round\"/>").find()).isFalse();
    }

    @Test
    void templatesHoldNothingInlineThatTheCspBlocks() throws IOException {
        assertThat(findings(files(TEMPLATES, ".html"), TEMPLATE_INLINE, true)).isEmpty();
    }

    @Test
    void theScansFindWhatTheyLookFor() {
        // the patterns themselves: each catches its target
        assertThat(TEMPLATE_FORBIDDEN.get(0).matcher("<p th:utext=\"${x}\">").find()).isTrue();
        assertThat(TEMPLATE_FORBIDDEN.get(2).matcher("<p>[(${x})]</p>").find()).isTrue();
        assertThat(SCRIPT_FORBIDDEN.get(3).matcher("document . write('x')").find()).isTrue();
        assertThat(SCRIPT_FORBIDDEN.get(4).matcher("window.eval(s)").find()).isTrue();
        assertThat(SCRIPT_FORBIDDEN.get(4).matcher("evaluate(s)").find()).isFalse();
        assertThat(SCRIPT_FORBIDDEN.get(5).matcher("var f = new  Function('a')").find()).isTrue();
        assertThat(TEMPLATE_INLINE.get(0).matcher("<script>alert(1)</script>").find()).isTrue();
        assertThat(TEMPLATE_INLINE.get(0).matcher("<script src=\"/app.js\" defer></script>").find()).isFalse();
        assertThat(TEMPLATE_INLINE.get(0).matcher("<script th:src=\"@{/live.js}\" defer></script>").find()).isFalse();
        assertThat(TEMPLATE_INLINE.get(1).matcher("<a onclick=\"x()\">").find()).isTrue();
        assertThat(TEMPLATE_INLINE.get(1).matcher("<a th:onclick=\"x()\">").find()).isTrue();
        assertThat(TEMPLATE_INLINE.get(2).matcher("<p style=\"color:red\">").find()).isTrue();
    }
}
