package aisdlc.ui;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.TestWatcher;

/**
 * Keeps the pages a test class renders (UI redesign plan, step 0), for two uses.
 *
 * <ul>
 *   <li><b>The preview.</b> Each page goes to {@code target/ui-preview/<class>/}, with the real style sheet and without its
 *       scripts, so it opens from disk in a browser; {@code target/ui-preview/index.html} lists them all. No server and no
 *       model call: this is what a person compares with the mock-ups.</li>
 *   <li><b>No dummy element.</b> Once every test of the class has run and passed, every link and form on its pages goes
 *       somewhere real ({@link WiredLinks}).</li>
 *   <li><b>The markup contract.</b> Once every test of the class has run and passed, each entry of {@link MarkupContract}
 *       for the screens the class answers for must be on at least one of its pages. When only some tests ran (one test
 *       run by hand), nothing is checked.</li>
 * </ul>
 *
 * <pre>
 *   &#64;RegisterExtension
 *   static final PageCollector PAGES = new PageCollector("timeline", "feature", "any");
 *   ...
 *   PAGES.keep(path, html);
 * </pre>
 */
public final class PageCollector implements BeforeAllCallback, BeforeEachCallback, TestWatcher, AfterAllCallback {

    /** Where the preview goes. */
    public static final Path PREVIEW = Path.of(System.getProperty("basedir", ".")).resolve("target/ui-preview");

    private static final Set<String> TEST_ANNOTATIONS = Set.of("Test", "ParameterizedTest", "RepeatedTest", "TestFactory",
            "TestTemplate");
    private static final Pattern SCRIPT = Pattern.compile("(?is)<script\\b[^>]*>\\s*</script>\\s*");
    private static final Pattern STYLESHEET = Pattern.compile("href=\"/app\\.css\"");

    private final List<String> screens;
    private final List<String> pages = new ArrayList<>();
    private final Set<String> passed = ConcurrentHashMap.newKeySet();
    private final Set<String> notPassed = ConcurrentHashMap.newKeySet();
    private final AtomicInteger count = new AtomicInteger();
    private volatile String className = "pages";
    private volatile String test = "page";

    /** @param screens the contract's pages this class answers for; none for a class that only feeds the preview */
    public PageCollector(String... screens) {
        for (String s : screens) {
            if (!MarkupContract.PAGES.contains(s) || "none".equals(s)) {
                throw new IllegalArgumentException("not a page of the markup contract: " + s);
            }
        }
        this.screens = List.of(screens);
    }

    /** Keeps a page as the server sent it; returns it, so a helper can keep and return in one line. */
    public String keep(String path, String html) {
        synchronized (pages) {
            pages.add(html);
        }
        save(path, html);
        return html;
    }

    /** Clears the class's pages of an earlier run, so the preview shows this run only. */
    @Override
    public void beforeAll(ExtensionContext context) throws IOException {
        className = context.getRequiredTestClass().getSimpleName();
        Path dir = PREVIEW.resolve(className);
        if (Files.isDirectory(dir)) {
            try (Stream<Path> s = Files.list(dir)) {
                for (Path f : s.toList()) {
                    Files.delete(f);
                }
            }
        }
    }

    @Override
    public void beforeEach(ExtensionContext context) {
        className = context.getRequiredTestClass().getSimpleName();
        test = context.getRequiredTestMethod().getName();
    }

    @Override
    public void testSuccessful(ExtensionContext context) {
        context.getTestMethod().ifPresent(m -> passed.add(m.getName()));
    }

    @Override
    public void testDisabled(ExtensionContext context, Optional<String> reason) {
        context.getTestMethod().ifPresent(m -> passed.add(m.getName()));
    }

    @Override
    public void testAborted(ExtensionContext context, Throwable cause) {
        context.getTestMethod().ifPresent(m -> notPassed.add(m.getName()));
    }

    @Override
    public void testFailed(ExtensionContext context, Throwable cause) {
        context.getTestMethod().ifPresent(m -> notPassed.add(m.getName()));
    }

    @Override
    public void afterAll(ExtensionContext context) {
        writeIndex();
        Set<String> declared = Arrays.stream(context.getRequiredTestClass().getDeclaredMethods())
                .filter(PageCollector::isTest).map(Method::getName).collect(Collectors.toSet());
        if (!notPassed.isEmpty() || !passed.containsAll(declared)) {
            return;
        }
        List<String> seen;
        synchronized (pages) {
            seen = List.copyOf(pages);
        }
        // the user's rule (2026-12-15): no dummy element; every link and form goes somewhere real
        Set<String> unwired = new java.util.LinkedHashSet<>();
        for (String html : seen) {
            unwired.addAll(WiredLinks.unwired(html));
        }
        assertThat(unwired).as("links and forms on the pages of %s that go nowhere real (WiredLinks). The pages are in %s",
                className, PREVIEW.resolve(className)).isEmpty();
        for (String screen : screens) {
            assertThat(MarkupContract.missing(screen, seen))
                    .as("markup-contract.txt: the hooks of page '%s' that none of the %d pages of %s has (a script or the"
                            + " UI run reads them; keep them, or change the contract, the reader and the template"
                            + " together). The pages are in %s", screen, seen.size(), className,
                            PREVIEW.resolve(className))
                    .isEmpty();
        }
    }

    private static boolean isTest(Method m) {
        for (Annotation a : m.getAnnotations()) {
            if (TEST_ANNOTATIONS.contains(a.annotationType().getSimpleName())) {
                return true;
            }
        }
        return false;
    }

    private void save(String path, String html) {
        String name = String.format("%03d-%s.html", count.incrementAndGet(), test);
        String page = "<!-- preview of " + path.replace("--", "- -") + ", from " + className + "." + test + " -->\n"
                + SCRIPT.matcher(STYLESHEET.matcher(html).replaceAll("href=\"../app.css\"")).replaceAll("");
        try {
            Path dir = Files.createDirectories(PREVIEW.resolve(className));
            Files.writeString(dir.resolve(name), page, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The style sheet beside the pages, and an index of every class's pages, newest run of each. */
    private static synchronized void writeIndex() {
        try {
            Files.createDirectories(PREVIEW);
            Path css = MarkupContract.STATIC.resolve("app.css");
            if (Files.isRegularFile(css)) {
                Files.copy(css, PREVIEW.resolve("app.css"), StandardCopyOption.REPLACE_EXISTING);
            }
            StringBuilder b = new StringBuilder("<!DOCTYPE html>\n<html lang=\"en\"><head><meta charset=\"utf-8\">"
                    + "<title>aisdlc UI preview</title></head><body>\n<h1>aisdlc UI preview</h1>\n"
                    + "<p>The pages the UI tests rendered, as the server sent them, with the style sheet and without"
                    + " scripts. Links and buttons do not work here.</p>\n");
            Set<String> classes = new TreeSet<>();
            try (Stream<Path> s = Files.list(PREVIEW)) {
                s.filter(Files::isDirectory).forEach(p -> classes.add(p.getFileName().toString()));
            }
            for (String c : classes) {
                b.append("<h2>").append(c).append("</h2>\n<ul>\n");
                try (Stream<Path> s = Files.list(PREVIEW.resolve(c))) {
                    for (String f : s.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".html")).sorted()
                            .toList()) {
                        b.append("<li><a href=\"").append(c).append('/').append(f).append("\">").append(f)
                                .append("</a></li>\n");
                    }
                }
                b.append("</ul>\n");
            }
            b.append("</body></html>\n");
            Files.writeString(PREVIEW.resolve("index.html"), b.toString(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
