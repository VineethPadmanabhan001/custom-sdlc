package aisdlc.probe.checks;

import aisdlc.core.Clock;
import aisdlc.core.Config;
import aisdlc.core.ProcessRunner;
import aisdlc.docs.AllowList;
import aisdlc.docs.DocsLog;
import aisdlc.docs.DocsWeb;
import aisdlc.docs.Hop;
import aisdlc.docs.Route;
import aisdlc.docs.UrlPolicy;
import aisdlc.guard.GuardState;
import aisdlc.install.CopilotCli;
import aisdlc.probe.MavenSettings;
import aisdlc.probe.Mode;
import aisdlc.probe.Outcome;
import aisdlc.probe.ProbeContext;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Check 16: does the jar reach the Maven mirror and the documentation sites, and by which route? Two routes are
 * tried in order (DD-25): {@code java} (HttpURLConnection with the system proxies) and, when that fails,
 * {@code powershell} (an inline {@code Invoke-WebRequest -UseDefaultCredentials}). Each route makes one GET to the mirror's
 * base URL (from {@code settings.xml}; this request is the probe's own, the mirror is not on the allow list) and one
 * GET per catalogue site through {@link DocsWeb}, so every hop passes the allow list and the text must be readable.
 *
 * <p>A route works when the mirror answers (any answer but a proxy-sign-in 407 or a server error; a mirror that asks for
 * a login still answers) and at least one catalogue page comes back as text. A single unreadable site is not a route
 * problem: it is listed, and the design's remedy is to drop or replace it. A route that gets no page in a row
 * ({@code Tuning.networkGiveUpAfter}) is abandoned, so a blocked network does not cost 45 timeouts.
 *
 * <p>The same check reads the CLI's web tool names ({@code copilot --available-tools no_such_tool}, no prompt, no
 * model call) and compares them with {@code guards.webTools}. Sites are named by group and number (the catalogue entry),
 * never by host.
 */
final class NetworkProbe extends BaseProbe {

    private static final Pattern TOOL_TOKEN = Pattern.compile("[A-Za-z][A-Za-z0-9_\\-*]{2,}");
    private static final Pattern WEBISH = Pattern.compile("(?i)web|fetch|search|^github-mcp-server-");

    NetworkProbe() {
        super("16", "Network reach: the Maven mirror and the documentation sites; web tool names", Mode.AUTO, "network.route");
    }

    /** What one route found. */
    private record RouteResult(String name, String mirror, boolean mirrorOk, int pages, int tried, List<String> unreadable,
                               boolean gaveUp) {

        boolean works() {
            return mirrorOk && pages > 0;
        }

        String summary() {
            return name + " route: mirror " + mirror + "; " + pages + " of " + tried + " catalogue pages readable"
                    + (gaveUp ? " (stopped early: no page in a row)" : "")
                    + (unreadable.isEmpty() ? "" : "; unreadable: " + String.join(", ", unreadable.subList(0, Math.min(8, unreadable.size())))
                    + (unreadable.size() > 8 ? ", and " + (unreadable.size() - 8) + " more" : ""));
        }
    }

    @Override
    public String waitNote() {
        return "reading the Maven mirror and every catalogue site; a blocked network can take a minute or more per route";
    }

    @Override
    public Outcome run(ProbeContext ctx) {
        Config cfg = ctx.config();
        Map<String, Object> hosts = cfg.getMap("network.docsHosts");
        AllowList all = AllowList.of(hosts, new ArrayList<>(hosts.keySet()));
        if (all.entries().isEmpty()) {
            return Outcome.fail("no catalogue sites in network.docsHosts (is the platform home found? set AISDLC_HOME)");
        }
        URI mirror = MavenSettings.mirrorUrl(ctx.env());
        if (mirror != null) {
            ctx.redactor().learnHost(mirror.getHost());
        }
        int timeout = cfg.getInt("network.docs.timeoutSeconds", 20);

        RouteResult java = tryRoute(ctx, "java", ctx.routes().java(timeout), mirror, all);
        String tools = webTools(ctx);
        boolean toolsOk = !tools.startsWith("MISMATCH");
        String toolsText = tools.startsWith("MISMATCH") ? tools.substring(8) : tools;
        if (java.works()) {
            String text = java.summary() + ". " + toolsText;
            return toolsOk ? Outcome.pass(text, Outcome.setting("network.route", "java"))
                    : Outcome.fail(text, Outcome.setting("network.route", "java"));
        }
        RouteResult ps = tryRoute(ctx, "powershell", ctx.routes().powershell(ctx.runner(), timeout, ctx.runDir()), mirror, all);
        if (ps.works()) {
            String text = java.summary() + ". " + ps.summary() + ". The Java route failed and the PowerShell route works, so the jar fetches"
                    + " through PowerShell 5.1. " + toolsText;
            return toolsOk ? Outcome.pass(text, Outcome.setting("network.route", "powershell"))
                    : Outcome.fail(text, Outcome.setting("network.route", "powershell"));
        }
        return Outcome.fail(java.summary() + ". " + ps.summary() + ". Neither route works, so network.route is left at its default"
                + " (design check 16: ask the network team; docs api still works through Maven). " + toolsText);
    }

    private RouteResult tryRoute(ProbeContext ctx, String name, Route route, URI mirror, AllowList all) {
        String mirrorText;
        boolean mirrorOk;
        if (mirror == null) {
            mirrorText = "not configured (no mirror with mirrorOf * in settings.xml), so not tried";
            mirrorOk = true;
        } else {
            try {
                Hop hop = route.get(mirror, 64 * 1024);
                int s = hop.status();
                mirrorOk = s > 0 && s != 407 && s < 500;
                mirrorText = (mirrorOk ? "answered " : "failed with ") + "HTTP " + s
                        + (s == 401 || s == 403 ? " (it asks for a login; Maven sends the credentials of settings.xml)" : "");
            } catch (IOException e) {
                mirrorOk = false;
                mirrorText = "not reached (" + e.getClass().getSimpleName() + ")";
            } catch (RuntimeException e) {
                mirrorOk = false;
                mirrorText = "not reached (" + e.getClass().getSimpleName() + ")";
            }
        }
        Config cfg = ctx.config();
        UrlPolicy policy = UrlPolicy.of(all, cfg.getInt("network.docs.maxUrlLength", 300));
        DocsWeb web = new DocsWeb(policy, route, new DocsLog(ctx.runDir().resolve("logs").resolve("docs-" + name + ".jsonl")),
                Clock.system(), cfg.getInt("network.docs.maxChars", 60000), cfg.getInt("network.docs.maxRedirects", 5));
        int pages = 0;
        int tried = 0;
        int streak = 0;
        boolean gaveUp = false;
        List<String> unreadable = new ArrayList<>();
        Map<String, Integer> perGroup = new java.util.LinkedHashMap<>();
        for (AllowList.Entry e : all.entries()) {
            if (pages == 0 && streak >= ctx.tuning().networkGiveUpAfter()) {
                gaveUp = true;
                break;
            }
            int number = perGroup.merge(e.group(), 1, Integer::sum);
            String id = e.group() + "[" + number + "]";
            tried++;
            DocsWeb.Result r = web.fetch("https://" + e.host() + e.pathPrefix(), "probe", "doctor-probe");
            if (r.ok() && !r.text().isBlank()) {
                pages++;
                streak = 0;
            } else {
                unreadable.add(id + " " + reasonOf(r));
                streak = r.ok() || r.refused() || r.status() != null ? 0 : streak + 1;
            }
        }
        return new RouteResult(name, mirrorText, mirrorOk, pages, tried, unreadable, gaveUp);
    }

    /** A short reason that holds no host: a status, a class name, or a fixed phrase. */
    static String reasonOf(DocsWeb.Result r) {
        if (r.ok()) {
            return "(no readable text)";
        }
        String reason = r.reason() == null ? "" : r.reason();
        if (r.refused()) {
            return reason.startsWith("redirect to") ? "(redirect outside the allow list)" : "(refused: " + clip(reason) + ")";
        }
        if (r.status() != null) {
            return "(HTTP " + r.status() + ")";
        }
        Matcher m = Pattern.compile("request failed: (\\w+)").matcher(reason);
        return m.find() ? "(" + m.group(1) + ")" : "(" + clip(reason) + ")";
    }

    private static String clip(String s) {
        String t = s.replaceAll("https?://\\S+", "<url>");
        return t.length() > 50 ? t.substring(0, 50) : t;
    }

    // ---- 16c: the web tool names ----

    /** A line for the evidence. It starts with {@code MISMATCH} when a web tool is not covered by {@code guards.webTools}. */
    private String webTools(ProbeContext ctx) {
        CopilotCli cli = ctx.env().copilot();
        if (cli == null) {
            return "Web tool names not read: the Copilot CLI was not found.";
        }
        ProcessRunner.Result r = ctx.runner().run(ctx.quick(cli.command("--available-tools", "no_such_tool"), ctx.runDir()));
        if (r.notStarted()) {
            return "Web tool names not read: the CLI could not be started.";
        }
        Set<String> names = webToolNames(r.out());
        if (names == null) {
            return "Web tool names not read: the CLI's answer has no list of disabled tools (VDI notes C3 gives them by hand).";
        }
        List<String> patterns = new ArrayList<>(ctx.config().getStringList("guards.webTools"));
        patterns.addAll(GuardState.DEFAULT_WEB_TOOLS);
        List<String> uncovered = names.stream().filter(n -> patterns.stream().noneMatch(p -> covers(p, n))).toList();
        if (uncovered.isEmpty()) {
            return "The CLI names " + names.size() + " web tools, all covered by guards.webTools.";
        }
        return "MISMATCH" + "Web tools the guard does not know: " + String.join(", ", uncovered)
                + "; add them to guards.webTools and keep them off every agent's tools.";
    }

    /** The names of tools that reach the web or search, from the text after "Disabled tools"; null when there is no such text. */
    static Set<String> webToolNames(String output) {
        String lower = output.toLowerCase(java.util.Locale.ROOT);
        int at = lower.indexOf("disabled tools");
        if (at < 0) {
            return null;
        }
        Set<String> names = new LinkedHashSet<>();
        Matcher m = TOOL_TOKEN.matcher(output.substring(at + "disabled tools".length()));
        while (m.find()) {
            String t = m.group();
            if ((t.contains("_") || t.startsWith("github-mcp-server-")) && WEBISH.matcher(t).find()) {
                names.add(t);
            }
        }
        return names;
    }

    static boolean covers(String pattern, String name) {
        return pattern.endsWith("*") ? name.startsWith(pattern.substring(0, pattern.length() - 1)) : name.equals(pattern);
    }

}
