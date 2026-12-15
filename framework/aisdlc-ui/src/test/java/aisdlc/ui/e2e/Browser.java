package aisdlc.ui.e2e;

import static aisdlc.ui.TestUi.signedInGet;
import static aisdlc.ui.TestUi.signedInPost;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * A browser without JavaScript for the end-to-end test (WP40): it gets pages and posts the forms they show, through
 * MockMvc and the real filters (the Host header and the cookie on every request, the Origin header on every change, as
 * {@code TestUi} does). A form is posted with its hidden fields as the page has them, plus what the person types; a
 * human-only button also sends {@code confirm=yes}, which {@code app.js} sets after the browser's confirmation (B-7).
 * Every page and every redirect it saw is kept, so a test can check that no secret reached one.
 */
final class Browser {

    private static final Pattern FORM = Pattern.compile("<form\\b([^>]*)>(.*?)</form>", Pattern.DOTALL);
    private static final Pattern INPUT = Pattern.compile("<input\\b([^>]*)>");
    private static final Pattern ATTRIBUTE = Pattern.compile("([a-zA-Z][\\w:-]*)=\"([^\"]*)\"");

    private final MockMvc mvc;
    private final int port;
    private final String cookie;
    private final List<String> seen = Collections.synchronizedList(new ArrayList<>());
    private final BiConsumer<String, String> pages;

    Browser(MockMvc mvc, int port, String cookie) {
        this(mvc, port, cookie, (path, html) -> { });
    }

    /** As the other, and each page it gets or a form posts back also goes to {@code pages} (the UI preview). */
    Browser(MockMvc mvc, int port, String cookie, BiConsumer<String, String> pages) {
        this.mvc = mvc;
        this.port = port;
        this.cookie = cookie;
        this.pages = pages;
    }

    /** A page the server answers with 200. */
    Page get(String path) throws Exception {
        MockHttpServletResponse res = mvc.perform(signedInGet(path, port, cookie)).andReturn().getResponse();
        String html = res.getContentAsString();
        seen.add(html);
        pages.accept(path, html);
        assertThat(res.getStatus()).as("GET %s: %s", path, html).isEqualTo(200);
        return new Page(path, html);
    }

    /** Posts the form with its hidden fields and {@code typed}; returns the response. */
    MockHttpServletResponse submit(Form form, Map<String, String> typed) throws Exception {
        MockHttpServletRequestBuilder b = signedInPost(form.action(), port, cookie);
        Map<String, String> fields = new LinkedHashMap<>(form.hidden());
        fields.putAll(typed);
        fields.forEach(b::param);
        MockHttpServletResponse res = mvc.perform(b).andReturn().getResponse();
        seen.add(res.getContentAsString());
        if (res.getRedirectedUrl() == null && !res.getContentAsString().isEmpty()) {
            pages.accept("POST " + form.action(), res.getContentAsString());
        }
        if (res.getRedirectedUrl() != null) {
            seen.add(res.getRedirectedUrl());
        }
        return res;
    }

    /** Posts the form and expects a redirect; returns where to. */
    String submitAndFollow(Form form, Map<String, String> typed) throws Exception {
        MockHttpServletResponse res = submit(form, typed);
        assertThat(res.getStatus()).as("POST %s %s: %s", form.action(), typed, res.getContentAsString())
                .isBetween(300, 399);
        return res.getRedirectedUrl();
    }

    /** Opens an event stream (SSE) and leaves it open; what it receives collects in the response. */
    MockHttpServletResponse stream(String path) throws Exception {
        return mvc.perform(signedInGet(path, port, cookie)).andExpect(request().asyncStarted()).andReturn().getResponse();
    }

    /** Every page body and redirect target seen so far. */
    String everythingSeen() {
        synchronized (seen) {
            return String.join("\n", seen);
        }
    }

    /** A page as the server sent it. */
    record Page(String path, String html) {

        List<Form> forms() {
            List<Form> out = new ArrayList<>();
            Matcher m = FORM.matcher(html);
            while (m.find()) {
                Map<String, String> attrs = attributes(m.group(1));
                Map<String, String> hidden = new LinkedHashMap<>();
                Matcher in = INPUT.matcher(m.group(2));
                while (in.find()) {
                    Map<String, String> a = attributes(in.group(1));
                    if ("hidden".equals(a.get("type")) && a.containsKey("name")) {
                        hidden.put(a.get("name"), a.getOrDefault("value", ""));
                    }
                }
                out.add(new Form(attrs.getOrDefault("action", ""), attrs.getOrDefault("class", ""), hidden, m.group(2)));
            }
            return out;
        }

        /** The one form that matches; fails, showing the page's forms, when there is none or more than one. */
        Form form(String what, Predicate<Form> which) {
            List<Form> found = forms().stream().filter(which).toList();
            assertThat(found).as("the form %s on %s; its forms: %s", what, path,
                    forms().stream().map(f -> f.cssClass() + " " + f.action() + " " + f.hidden()).toList()).hasSize(1);
            return found.get(0);
        }

        /** The one form with this class. */
        Form formWithClass(String cssClass) {
            return form("." + cssClass, f -> List.of(f.cssClass().split("\\s+")).contains(cssClass));
        }

        /** The one form whose action ends with this and whose hidden fields include these. */
        Form formTo(String actionEnd, Map<String, String> hidden) {
            return form(actionEnd + " " + hidden, f -> f.action().endsWith(actionEnd)
                    && hidden.entrySet().stream().allMatch(e -> e.getValue().equals(f.hidden().get(e.getKey()))));
        }

        boolean has(Predicate<Form> which) {
            return forms().stream().anyMatch(which);
        }
    }

    /** A form of a page: where it posts, its class, its hidden fields, and its inner HTML. */
    record Form(String action, String cssClass, Map<String, String> hidden, String body) {
    }

    private static Map<String, String> attributes(String tag) {
        Map<String, String> out = new LinkedHashMap<>();
        Matcher m = ATTRIBUTE.matcher(tag);
        while (m.find()) {
            out.put(m.group(1), unescape(m.group(2)));
        }
        return out;
    }

    /** The entities Thymeleaf writes in attribute values. */
    static String unescape(String s) {
        return s.replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&amp;", "&");
    }

    /** As Thymeleaf escapes text, for looking for a value in a page. */
    static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
}
