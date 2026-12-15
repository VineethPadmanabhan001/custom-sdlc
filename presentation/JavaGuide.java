import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Makes {@code presentation/aisdlc-java-guide.html} from the README.md of each Java project, so the guide says what the
 * READMEs say. Run it from the repo's root after a change to a README:
 *
 * <pre>java presentation/JavaGuide.java</pre>
 *
 * It needs no build and no library. Style and script come from the user guide, so all guides look the same.
 * {@code ModuleReadmesTest} fails when the guide is older than the READMEs.
 */
public class JavaGuide {

    private static final Path ROOT = Path.of("").toAbsolutePath();

    /** The rows of the map: a project uses only projects of its own row and of the rows below. */
    private static final Map<String, List<String>> ROWS = new LinkedHashMap<>();

    static {
        ROWS.put("What people start", List.of("cli", "ui", "install", "probe", "dist", "evals"));
        ROWS.put("Runs the workflow", List.of("runner", "engine"));
        ROWS.put("Does one job each", List.of("ingest", "questions", "contract", "plan", "build", "vcs", "report", "guard", "lint",
                "knowledge", "deps", "docs"));
        ROWS.put("Knows Copilot", List.of("copilot-current", "copilot-legacy", "copilot", "watch"));
        ROWS.put("Under everything", List.of("core"));
    }

    /** One README, cut into its parts. */
    private record Readme(String name, String goal, Map<String, String> parts) {
    }

    private static int commands;

    public static void main(String[] args) throws IOException {
        Path framework = ROOT.resolve("framework");
        if (!Files.isRegularFile(framework.resolve("pom.xml"))) {
            System.err.println("Run it from the root of the aisdlc repo: java presentation/JavaGuide.java");
            System.exit(2);
        }
        Map<String, Readme> all = new LinkedHashMap<>();
        for (List<String> row : ROWS.values()) {
            for (String n : row) {
                all.put(n, read(framework.resolve("aisdlc-" + n).resolve("README.md"), n));
            }
        }
        Matcher m = Pattern.compile("<module>aisdlc-([^<]+)</module>").matcher(text(framework.resolve("pom.xml")));
        while (m.find()) {
            if (!all.containsKey(m.group(1))) {
                System.err.println("aisdlc-" + m.group(1) + " stands in no row of the map: add it to ROWS in JavaGuide.java");
                System.exit(1);
            }
        }
        checkRows(all);
        Path out = ROOT.resolve("presentation/aisdlc-java-guide.html");
        Files.writeString(out, page(all), StandardCharsets.UTF_8);
        System.out.println("written: " + ROOT.relativize(out) + ", " + all.size() + " projects, " + commands + " commands");
    }

    private static String text(Path p) throws IOException {
        return Files.readString(p, StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    private static Readme read(Path file, String name) throws IOException {
        String s = text(file);
        Map<String, String> parts = new LinkedHashMap<>();
        String[] cut = s.split("(?m)^## ");
        for (int i = 1; i < cut.length; i++) {
            int n = cut[i].indexOf('\n');
            parts.put(cut[i].substring(0, n).strip(), cut[i].substring(n + 1).strip());
        }
        return new Readme(name, cut[0].replaceFirst("(?s)^# [^\\n]*\\n", "").strip(), parts);
    }

    /** The map's rule, checked against "Uses", so the picture cannot lie. */
    private static void checkRows(Map<String, Readme> all) {
        List<String> rows = new ArrayList<>(ROWS.keySet());
        Map<String, Integer> row = new LinkedHashMap<>();
        for (int i = 0; i < rows.size(); i++) {
            for (String n : ROWS.get(rows.get(i))) {
                row.put(n, i);
            }
        }
        for (Readme r : all.values()) {
            Matcher m = Pattern.compile("(?m)^- \\*\\*Uses:\\*\\*(.*)$").matcher(r.parts().getOrDefault("Where it sits", ""));
            Matcher u = Pattern.compile("`aisdlc-([a-z-]+)`").matcher(m.find() ? m.group(1) : "");
            while (u.find()) {
                if (row.get(u.group(1)) < row.get(r.name())) {
                    System.err.println("aisdlc-" + r.name() + " uses aisdlc-" + u.group(1) + ", which stands in a higher row");
                    System.exit(1);
                }
            }
        }
    }

    // ---- the page ----

    private static String page(Map<String, Readme> all) throws IOException {
        String guide = text(ROOT.resolve("presentation/aisdlc-user-guide.html"));
        String css = guide.substring(guide.indexOf("<style>") + 7, guide.indexOf("</style>"));
        String js = guide.substring(guide.lastIndexOf("<script>") + 8, guide.lastIndexOf("</script>"));
        StringBuilder toc = new StringBuilder("<div class=\"grp\">START HERE</div><a href=\"#map\">The map</a><a href=\"#change\">I want to "
                + "change something</a><a href=\"#work\">Build, test, try</a><a href=\"#rules\">Rules for every change</a>");
        StringBuilder change = new StringBuilder();
        StringBuilder cards = new StringBuilder();
        StringBuilder map = new StringBuilder();
        ROWS.forEach((title, names) -> {
            toc.append("<div class=\"grp\">").append(title.toUpperCase(Locale.ROOT)).append("</div>");
            map.append("<div class=\"layer\"><span>").append(title).append("</span><div>");
            cards.append("<section id=\"row-").append(anchor(title)).append("\"><h2>").append(title).append("</h2>");
            for (String n : names) {
                Readme r = all.get(n);
                toc.append("<a href=\"#").append(n).append("\">").append(n).append("</a>");
                map.append("<a href=\"#").append(n).append("\" title=\"").append(esc(r.goal())).append("\">").append(n).append("</a>");
                cards.append(card(r));
                change.append("<div class=\"to\" data-s><code>aisdlc-").append(n).append("</code>");
                Matcher h = Pattern.compile("(?m)^### (.*)$").matcher(r.parts().getOrDefault("Extend it", ""));
                while (h.find()) {
                    change.append("<a href=\"#").append(n).append('-').append(anchor(h.group(1))).append("\">").append(inline(h.group(1)))
                            .append("</a>");
                }
                change.append("</div>");
            }
            map.append("</div></div>");
            cards.append("</section>");
        });
        return "<!DOCTYPE html>\n<html lang=\"en\">\n<head>\n<meta charset=\"utf-8\">\n<meta name=\"viewport\" content=\"width=device-width,"
                + " initial-scale=1\">\n<title>aisdlc Java guide</title>\n<style>" + css + STYLE + "</style>\n</head>\n<body>\n"
                + "<header class=\"top\"><strong>aisdlc Java guide</strong><input id=\"q\" type=\"search\" placeholder=\"Search, for example: "
                + "document\" aria-label=\"Search this guide\"></header>\n<div class=\"wrap\">\n<nav class=\"toc\" aria-label=\"Contents\">" + toc
                + "</nav>\n<main>\n<h1>aisdlc Java guide</h1>\n<p class=\"lead\">For Java developers who look after aisdlc or add to it. What each "
                + "of the " + all.size() + " projects is for, where to start reading, and how to extend it.</p>\n<p>Each project also has this "
                + "text as its own <code>README.md</code>. How to install and release is in the <a href=\"aisdlc-admin-guide.html\">admin guide</a>."
                + "</p>\n<p id=\"none\" class=\"note\">Nothing matches.</p>\n<section id=\"map\"><h2>The map</h2><p>A project uses only projects "
                + "of its own row and of the rows below it. Point at a name to see what it is for.</p><div class=\"layers card\">" + map
                + "</div></section>\n<section id=\"change\"><h2>I want to change something</h2><p>Each line leads to the steps. The search field at the top finds one fast.</p>"
                + "<div class=\"changes\">" + change
                + "</div></section>\n" + work() + cards
                + "<footer>Made from the README.md files by <code>java presentation/JavaGuide.java</code>.</footer>\n</main></div>\n<script>" + js
                + OPEN + "</script>\n</body>\n</html>\n";
    }

    private static String work() {
        return "<section id=\"work\"><h2>Build, test, try</h2><p>You need a JDK 17 or later and Maven. Open the folder <code>framework</code> "
                + "in your editor as a Maven project.</p>"
                + cmd("Once, and after a change in a project that others use. No tests, about a minute", "cd framework\nmvn -B install -DskipTests")
                + cmd("The tests of one test class, from the folder framework", "mvn -B -pl aisdlc-plan -am \"-Dtest=PlanCheckTest\" "
                        + "\"-Dsurefire.failIfNoSpecifiedTests=false\" test")
                + cmd("Before you hand a change over: all tests. About 45 minutes", "mvn -B clean verify")
                + cmd("Also after any change to the guards", "pwsh -File platform\\guards\\Test-Guard.ps1")
                + "<div class=\"note\"><b>Is drive C: nearly full?</b>Then send the temporary files to another drive first. The commands are in the "
                + "<a href=\"aisdlc-admin-guide.html#build\">admin guide</a>.</div>"
                + "<p><b>Try a change for real.</b> Make a practice workspace from your build. It is a separate installation with a sample service, and "
                + "it touches nothing of yours. The steps are in the <a href=\"aisdlc-admin-guide.html#practice\">admin guide</a>.</p>"
                + "<p><b>Try a change with real agents.</b> <code>framework\\evals\\ui\\Invoke-UiRun.ps1</code> plays a developer through the web UI. "
                + "It uses Copilot credits: about 380 for the sample feature.</p></section>\n"
                + "<section id=\"rules\"><h2>Rules for every change</h2><ul>"
                + "<li><b>Why things are as they are</b> is in <code>decisions.md</code> and <code>design.md</code>. Read the entry before you undo "
                + "something that looks odd.</li>"
                + "<li><b>Write down what you decide:</b> a line in <code>decisions.md</code>, and what you did in <code>build-journal.md</code>.</li>"
                + "<li><b>New checks warn, they do not block.</b> A team can make a check strict in its settings.</li>"
                + "<li><b>The terminal and the web UI do the same.</b> Put an action into the engine, never into one of the two.</li>"
                + "<li><b>An agent's word is never a result.</b> Files and checks are. Agents cannot commit, push, approve or answer.</li>"
                + "<li><b>Keep the READMEs true.</b> A test fails when one names a class or a file that is gone. After a change to one, run:</li></ul>"
                + cmd("From the root of the repo", "java presentation/JavaGuide.java") + "</section>\n";
    }

    private static String card(Readme r) {
        StringBuilder b = new StringBuilder("<details data-s id=\"" + r.name() + "\"><summary><code>aisdlc-" + r.name() + "</code><span "
                + "class=\"goal\">" + inline(r.goal()) + "</span></summary>");
        r.parts().forEach((title, body) -> b.append("<h3>").append(title).append("</h3>").append(markdown(body, r.name())));
        return b.append("</details>").toString();
    }

    private static String cmd(String what, String command) {
        String id = "j" + ++commands;
        return "<div class=\"cmd\"><div class=\"bar\"><span class=\"where\">PowerShell</span><span class=\"what\">" + esc(what)
                + "</span><button type=\"button\" class=\"copy\" data-for=\"" + id + "\">Copy</button></div><pre id=\"" + id + "\">" + esc(command)
                + "</pre></div>";
    }

    // ---- the little Markdown the READMEs use ----

    private static String markdown(String text, String project) {
        StringBuilder b = new StringBuilder();
        String open = "";
        String[] lines = text.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String l = lines[i];
            String want = l.startsWith("- ") ? "ul" : l.matches("\\d+\\. .*") ? "ol" : "";
            boolean nested = !open.isEmpty() && l.matches("\\s{2,}- .*");
            if (!open.isEmpty() && !want.equals(open) && !nested && !l.isBlank()) {
                b.append("</").append(open).append('>');
                open = "";
            }
            if (nested) {
                b.append("<br>").append(inline(l.strip().substring(2)));
            } else if (!want.isEmpty()) {
                if (open.isEmpty()) {
                    b.append('<').append(want).append('>');
                    open = want;
                }
                b.append("<li>").append(inline(l.replaceFirst("^(?:- |\\d+\\. )", "")));
            } else if (l.startsWith("### ")) {
                b.append("<h4 id=\"").append(project).append('-').append(anchor(l.substring(4))).append("\">").append(inline(l.substring(4)))
                        .append("</h4>");
            } else if (l.startsWith("    ") || l.startsWith("```")) {
                boolean fence = l.startsWith("```");
                StringBuilder code = new StringBuilder(fence ? "" : l.substring(4));
                while (i + 1 < lines.length && (fence ? !lines[i + 1].startsWith("```") : lines[i + 1].startsWith("    "))) {
                    code.append(code.isEmpty() ? "" : "\n").append(fence ? lines[++i] : lines[++i].substring(4));
                }
                i += fence ? 1 : 0;
                String c = code.toString();
                b.append(c.startsWith("mvn ") ? cmd("In the folder framework", c) : c.startsWith("java ") || c.startsWith("pwsh ")
                        ? cmd("", c) : "<pre class=\"plain\">" + esc(c) + "</pre>");
            } else if (l.startsWith("|")) {
                b.append("<div class=\"tablebox\"><table><thead>").append(row(l, "th")).append("</thead><tbody>");
                i++; // the line under the head
                while (i + 1 < lines.length && lines[i + 1].startsWith("|")) {
                    b.append(row(lines[++i], "td"));
                }
                b.append("</tbody></table></div>");
            } else if (!l.isBlank()) {
                b.append("<p>").append(inline(l.strip())).append("</p>");
            }
        }
        return b.append(open.isEmpty() ? "" : "</" + open + ">").toString();
    }

    private static String row(String line, String cell) {
        StringBuilder b = new StringBuilder("<tr>");
        for (String c : line.strip().replaceAll("^\\||\\|$", "").split("(?<!\\\\)\\|")) {
            b.append('<').append(cell).append('>').append(inline(c.strip().replace("\\|", "|"))).append("</").append(cell).append('>');
        }
        return b.append("</tr>").toString();
    }

    private static String inline(String s) {
        StringBuilder b = new StringBuilder();
        String[] parts = s.split("`", -1);
        for (int i = 0; i < parts.length; i++) {
            String p = esc(parts[i]);
            b.append(i % 2 == 1 && i < parts.length - 1 ? "<code>" + p + "</code>" : p.replaceAll("\\*\\*([^*]+)\\*\\*", "<b>$1</b>")
                    .replaceAll("\\[([^\\]]+)\\]\\([^)]+\\)", "$1"));
        }
        // a bold text with code in it
        return b.toString().replaceAll("\\*\\*(.+?)\\*\\*", "<b>$1</b>");
    }

    private static String anchor(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static final String STYLE = """

            .layers{display:grid;gap:12px}.layer{display:grid;grid-template-columns:150px minmax(0,1fr);gap:14px;align-items:center}
            .layer>span{color:var(--muted);font-size:14.5px}.layer>div{display:flex;flex-wrap:wrap;gap:8px}
            .layer a{background:#0b6e5f;color:#fff;text-decoration:none;font-weight:600;font-size:14.5px;border-radius:5px;padding:4px 12px}
            .layer a:hover{filter:brightness(1.15)}.layer:nth-child(1) a{background:#a84208}.layer:nth-child(4) a{background:#0f6cbd}.layer:nth-child(5) a{background:#18304f}
            .changes{display:grid;grid-template-columns:repeat(auto-fill,minmax(330px,1fr));gap:22px 28px;margin-top:16px}.to a{display:block;padding:3px 0}.to>code{display:inline-block;margin-bottom:4px;font-weight:600}
            summary{display:flex;flex-wrap:wrap;gap:4px 16px;align-items:baseline}summary::before{content:"+";font-weight:700;color:var(--blue);width:12px}details[open] summary::before{content:"\\2212"}summary::-webkit-details-marker{display:none}
            summary .goal{font-weight:400;flex:1 1 420px}details h3{margin-top:26px}h4{font-size:16px;margin:18px 0 4px;scroll-margin-top:72px}
            pre.plain{background:#f0f0f0;border-radius:6px;padding:10px 14px;font:14px/1.5 Consolas,monospace;white-space:pre-wrap}
            @media(max-width:700px){.layer{grid-template-columns:1fr;gap:4px}}
            """;

    /** Opens the project a link leads to. */
    private static final String OPEN = """

            (function(){function go(){var t=location.hash&&document.getElementById(decodeURIComponent(location.hash.slice(1)));if(!t)return;
            var d=t.closest('details');if(d){d.open=true;t.scrollIntoView()}}
            window.addEventListener('hashchange',go);document.addEventListener('click',function(e){var a=e.target.closest&&e.target.closest('a[href^="#"]');
            if(a&&a.getAttribute('href')===location.hash)setTimeout(go,0)});go()})();
            """;
}
