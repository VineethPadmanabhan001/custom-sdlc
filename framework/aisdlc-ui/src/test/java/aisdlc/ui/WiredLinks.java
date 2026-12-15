package aisdlc.ui;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;

/**
 * The user's rule for the redesign (2026-12-15): "no dummy feature in any screen without reason". Every link and form on
 * a page the UI draws goes somewhere real: a link to a GET route of the UI or one of its static files, a form to a route
 * of its method, an in-page link to an element of the page. A bare {@code #} or an empty action never passes.
 *
 * <p>The routes are read from the controllers' own mapping annotations, the test-only ones included, so the check cannot
 * drift from the code. Allowed besides: {@code href=""} (reload this page: the "run changed" notice), the favicon's
 * {@code data:,}, and an {@code http(s)} address from the state (a pull request's own page).
 */
public final class WiredLinks {

    private static final Pattern TAG = Pattern.compile("(?is)<(a|form|link)\\b([^>]*)>");
    private static final Pattern ATTRIBUTE = Pattern.compile("([a-zA-Z][\\w:-]*)=\"([^\"]*)\"");
    private static final Set<String> STATIC = Set.of("/app.css", "/app.js", "/live.js", "/review.js");

    private static volatile Map<Pattern, Set<String>> routes;

    private WiredLinks() {
    }

    /** What on the page goes nowhere real, one line each; empty when everything is wired. */
    public static List<String> unwired(String html) {
        List<String> out = new ArrayList<>();
        Matcher m = TAG.matcher(html);
        while (m.find()) {
            String tag = m.group(1).toLowerCase();
            Map<String, String> a = MarkupContract.attributes(m.group(2));
            String problem = switch (tag) {
                case "a" -> a.containsKey("href") ? link(a.get("href"), html) : null;
                case "link" -> a.containsKey("href") && !a.get("href").equals("data:,") && !STATIC.contains(a.get("href"))
                        ? "a stylesheet or icon the UI does not serve" : null;
                default -> form(a.getOrDefault("action", ""), a.getOrDefault("method", "get"));
            };
            if (problem != null) {
                out.add(problem + ": " + m.group().replaceAll("\\s+", " "));
            }
        }
        return out;
    }

    private static String link(String href, String html) {
        if (href.isEmpty()) {
            return null; // reload this page
        }
        if (href.equals("#")) {
            return "a link to nowhere";
        }
        if (href.startsWith("#")) {
            return html.contains("id=\"" + href.substring(1) + "\"") ? null : "a link to an element the page does not have";
        }
        if (href.startsWith("https://") || href.startsWith("http://")) {
            return null;
        }
        if (!href.startsWith("/")) {
            return "a link the UI cannot serve";
        }
        String path = strip(href);
        return STATIC.contains(path) || matches(path, "GET") ? null : "a link to no GET route";
    }

    private static String form(String action, String method) {
        if (action.isEmpty() || action.equals("#")) {
            return "a form that posts nowhere";
        }
        if (!action.startsWith("/")) {
            return "a form the UI cannot take";
        }
        return matches(strip(action), method.toUpperCase()) ? null : "a form to no " + method.toUpperCase() + " route";
    }

    private static String strip(String url) {
        int cut = url.length();
        for (char c : new char[] {'?', '#'}) {
            int i = url.indexOf(c);
            if (i >= 0 && i < cut) {
                cut = i;
            }
        }
        return url.substring(0, cut);
    }

    private static boolean matches(String path, String method) {
        for (Map.Entry<Pattern, Set<String>> r : routes().entrySet()) {
            if ((r.getValue().isEmpty() || r.getValue().contains(method)) && r.getKey().matcher(path).matches()) {
                return true;
            }
        }
        return false;
    }

    /** Each route of the UI's controllers as a pattern, with its methods (none: any method). */
    static Map<Pattern, Set<String>> routes() {
        if (routes == null) {
            Map<Pattern, Set<String>> found = new LinkedHashMap<>();
            ClassPathScanningCandidateComponentProvider scan = new ClassPathScanningCandidateComponentProvider(false);
            scan.addIncludeFilter(new AnnotationTypeFilter(Controller.class));
            for (BeanDefinition d : scan.findCandidateComponents("aisdlc.ui")) {
                Class<?> type;
                try {
                    type = Class.forName(d.getBeanClassName());
                } catch (ClassNotFoundException e) {
                    throw new IllegalStateException(e);
                }
                RequestMapping base = AnnotatedElementUtils.findMergedAnnotation(type, RequestMapping.class);
                String[] prefixes = base == null || base.path().length == 0 ? new String[] {""} : base.path();
                for (java.lang.reflect.Method m : type.getDeclaredMethods()) {
                    RequestMapping r = AnnotatedElementUtils.findMergedAnnotation(m, RequestMapping.class);
                    if (r == null) {
                        continue;
                    }
                    Set<String> methods = new java.util.TreeSet<>();
                    for (RequestMethod rm : r.method()) {
                        methods.add(rm.name());
                    }
                    String[] paths = r.path().length == 0 ? new String[] {""} : r.path();
                    for (String prefix : prefixes) {
                        for (String p : paths) {
                            found.merge(pattern(prefix + p), methods, (x, y) -> {
                                Set<String> both = new java.util.TreeSet<>(x);
                                both.addAll(y);
                                return x.isEmpty() || y.isEmpty() ? Set.of() : both;
                            });
                        }
                    }
                }
            }
            routes = found;
        }
        return routes;
    }

    /** {@code /r/{repo}/f/{feature}/questions} as a pattern; a variable is one path segment. */
    static Pattern pattern(String route) {
        StringBuilder b = new StringBuilder();
        Matcher v = Pattern.compile("\\{[^}]+}").matcher(route);
        int at = 0;
        while (v.find()) {
            b.append(Pattern.quote(route.substring(at, v.start()))).append("[^/]+");
            at = v.end();
        }
        b.append(Pattern.quote(route.substring(at)));
        return Pattern.compile(b.toString());
    }
}
