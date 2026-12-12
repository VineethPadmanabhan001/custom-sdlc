package aisdlc.watch.cli;

import aisdlc.core.AisdlcException;
import aisdlc.core.Clock;
import aisdlc.core.Config;
import aisdlc.core.Git;
import aisdlc.core.Json;
import aisdlc.watch.ActivityModel;
import aisdlc.watch.Agent;
import aisdlc.watch.BuildLogFeed;
import aisdlc.watch.HookFeed;
import aisdlc.watch.Item;
import aisdlc.watch.SessionFinder;
import aisdlc.watch.SessionFinder.Session;
import aisdlc.watch.SessionLog;
import aisdlc.watch.Sleeper;
import aisdlc.watch.TextRenderer;
import com.fasterxml.jackson.core.json.JsonWriteFeature;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectWriter;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.function.Function;
import java.util.function.Predicate;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/**
 * {@code aisdlc watch}: shows, live, what each agent of the repo's Copilot CLI session is doing (D-060). Read-only:
 * it never writes under the Copilot folder and sends nothing anywhere.
 *
 * <p>Sources: the CLI's session log ({@code session-state/<id>/events.jsonl}), or the hook feed that the guard writes
 * under {@code .aisdlc/local/activity/}. {@code watch.source} (or {@code --source}) picks one; {@code auto} uses the
 * session log when a session of the repo is found, else the hook feed. The first line says which source is used.
 */
@Command(name = "watch", sortOptions = false,
        description = {"Show, live, what each agent of the repo's Copilot CLI session is doing.",
            "Read-only: it changes nothing under the Copilot folder and sends nothing anywhere. Ctrl+C stops it."})
public class WatchCommand implements Callable<Integer> {

    enum Source {
        AUTO, SESSION_LOG, HOOKS;

        static Source parse(String text) {
            String t = text == null ? "auto" : text.trim().toLowerCase(Locale.ROOT);
            return switch (t) {
                case "", "auto" -> AUTO;
                case "session-log", "session_log", "log" -> SESSION_LOG;
                case "hooks", "hook", "hook-feed" -> HOOKS;
                default -> throw AisdlcException.usage("watch source must be auto, session-log or hooks, not '" + text + "'");
            };
        }
    }

    @Option(names = "--agent", paramLabel = "<name>",
            description = "Only this agent's items (its name or label, case-insensitive; 'main' for the main session).")
    String agent;

    @Option(names = "--list", description = "Print a table of the session's agents and exit.")
    boolean list;

    @Option(names = "--session", paramLabel = "<id>", description = "Watch this session (its folder name under session-state).")
    String session;

    @Option(names = "--once", description = "Print the last items of the repo's newest session and exit (exit 2 when none is found).")
    boolean once;

    @Option(names = "--last", paramLabel = "<n>", defaultValue = "20", description = "How many earlier items to print first (default: ${DEFAULT-VALUE}).")
    int last;

    @Option(names = "--verbose", description = "Also print every tool completion, with its duration and the first line of its result.")
    boolean verbose;

    @Option(names = "--json", description = "Print one JSON object per item instead of text.")
    boolean json;

    @Option(names = "--copilot-home", paramLabel = "<dir>",
            description = "The Copilot folder (default: config watch.copilotHome, else COPILOT_HOME, else ~/.copilot).")
    Path copilotHome;

    @Option(names = "--source", paramLabel = "auto|session-log|hooks", description = "Where to read from (default: config watch.source, else auto).")
    String source;

    @Option(names = "--repo", hidden = true, description = "Repo root (default: the nearest folder with .git above the current folder).")
    Path repo;

    @Spec
    CommandSpec spec;

    /** Milliseconds between polls of the log. */
    long pollMillis = 500;

    /** Polls between two scans for a live session, and between two checks that the followed session is still live. */
    int pollsPerScan = 4;

    private final Function<String, String> env;
    private final Sleeper sleeper;
    private final Clock clock;
    private final ZoneId zone;
    private TextRenderer renderer;
    private ObjectWriter jsonWriter;
    /** The lines of the build that precheck or test runs, from logs/current.json (D-060). */
    private BuildLogFeed builds;

    public WatchCommand() {
        this(System::getenv, Sleeper.system(), Clock.system(), ZoneId.systemDefault());
    }

    /** For tests: own environment, sleeper, clock and time zone. */
    public WatchCommand(Function<String, String> env, Sleeper sleeper, Clock clock, ZoneId zone) {
        this.env = env;
        this.sleeper = sleeper;
        this.clock = clock;
        this.zone = zone;
    }

    @Override
    public Integer call() {
        if (last < 0) {
            throw AisdlcException.usage("--last must be 0 or more");
        }
        Path root = repoRoot();
        Config cfg = Config.load(root);
        Source src = Source.parse(source != null ? source : cfg.getString("watch.source", "auto"));
        if (session != null && src == Source.HOOKS) {
            throw AisdlcException.usage("--session reads the CLI's session log; it cannot be used with --source hooks");
        }
        SessionFinder finder = new SessionFinder(
                SessionFinder.copilotHome(copilotHome, cfg.getString("watch.copilotHome"), env), root);
        renderer = new TextRenderer(zone, verbose);
        jsonWriter = Json.mapper().writer().with(JsonWriteFeature.ESCAPE_NON_ASCII.mappedFeature());
        builds = new BuildLogFeed(root, verbose, last, clock);
        try {
            if (list || once) {
                return list ? listOnce(root, finder, src) : printOnce(root, finder, src);
            }
            return follow(root, finder, src);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return 0;
        }
    }

    // ---- --once and --list ----

    private int printOnce(Path root, SessionFinder finder, Source src) {
        Optional<Session> s = src == Source.HOOKS ? Optional.empty() : chosen(finder);
        if (s.isPresent()) {
            ActivityModel model = new ActivityModel(s.get().cwd());
            List<Item> items = model.acceptAll(SessionLog.readAll(s.get().events()));
            sourceLine(s.get());
            printLast(items);
            printAll(builds.snapshot(last));
            return 0;
        }
        HookFeed feed = fallbackFeed(root, finder, src);
        List<Item> items = feed.poll();
        status("source: hook feed (" + feed.dir() + ")");
        printLast(items);
        printAll(builds.snapshot(last));
        return 0;
    }

    private int listOnce(Path root, SessionFinder finder, Source src) {
        Optional<Session> s = src == Source.HOOKS ? Optional.empty() : chosen(finder);
        List<Agent> agents;
        Instant until;
        Map<String, Object> head = new LinkedHashMap<>();
        if (s.isPresent()) {
            ActivityModel model = new ActivityModel(s.get().cwd());
            model.acceptAll(SessionLog.readAll(s.get().events()));
            agents = model.agents();
            boolean live = s.get().live() && !model.ended();
            until = live ? clock.now() : model.lastTime();
            head.put("source", "session-log");
            head.put("session", s.get().id());
            head.put("live", live);
            if (!json) {
                sourceLine(s.get());
            }
        } else {
            HookFeed feed = fallbackFeed(root, finder, src);
            feed.poll();
            agents = feed.agents();
            until = feed.lastTime();
            head.put("source", "hooks");
            if (!json) {
                status("source: hook feed (" + feed.dir() + ")");
            }
        }
        List<Agent> shown = agents.stream().filter(a -> agent == null || a.matches(agent)).toList();
        if (json) {
            List<Map<String, Object>> rows = new ArrayList<>();
            for (Agent a : shown) {
                rows.add(agentJson(a, until));
            }
            head.put("agents", rows);
            println(write(head));
        } else {
            renderer.table(shown, until).forEach(this::println);
        }
        return 0;
    }

    /** {@code --session}, else the finder's choice among all the repo's sessions (live ones first). */
    private Optional<Session> chosen(SessionFinder finder) {
        if (session != null) {
            Optional<Session> s = finder.byId(session);
            if (s.isEmpty()) {
                throw AisdlcException.usage("no session '" + session + "' with an events.jsonl under " + finder.stateDir());
            }
            return s;
        }
        return finder.find(false, x -> false);
    }

    private HookFeed fallbackFeed(Path root, SessionFinder finder, Source src) {
        HookFeed feed = new HookFeed(root);
        if (src == Source.HOOKS && !feed.exists()) {
            throw AisdlcException.usage("no hook feed in " + feed.dir() + " (the guard writes it during a session)");
        }
        if (src == Source.SESSION_LOG || !feed.exists()) {
            throw AisdlcException.usage("no Copilot session found for " + root + " under " + finder.stateDir()
                    + (src == Source.SESSION_LOG ? "" : ", and no hook feed in " + feed.dir()));
        }
        return feed;
    }

    // ---- following ----

    private int follow(Path root, SessionFinder finder, Source src) throws InterruptedException {
        if (src == Source.HOOKS
                || src == Source.AUTO && session == null && finder.scan().isEmpty() && new HookFeed(root).exists()) {
            return followFeed(root);
        }
        return followLog(root, finder);
    }

    private int followFeed(Path root) throws InterruptedException {
        HookFeed feed = new HookFeed(root);
        status("source: hook feed (" + feed.dir() + "); Ctrl+C to stop");
        boolean first = true;
        while (true) {
            List<Item> items = feed.poll();
            if (first) {
                printLast(items);
                first = false;
            } else {
                printAll(items);
            }
            pause(pollMillis);
        }
    }

    /** Prints the build lines that arrived, then waits (D-060: a precheck or test shows its lines as they come). */
    private void pause(long millis) throws InterruptedException {
        printAll(builds.poll());
        sleeper.sleep(millis);
    }

    /** The session being followed. */
    private static final class Followed {
        final Session session;
        final SessionLog log;
        ActivityModel model;
        boolean fresh = true;

        Followed(Session session) {
            this.session = session;
            this.log = new SessionLog(session.events());
            this.model = new ActivityModel(session.cwd());
        }
    }

    private int followLog(Path root, SessionFinder finder) throws InterruptedException {
        Map<String, Long> endedAt = new HashMap<>();
        Predicate<Session> skip = s -> {
            Long size = endedAt.get(s.id());
            return size != null && sizeOf(s.events()) <= size;
        };
        Followed cur = null;
        Followed previous = null;
        boolean saidWaiting = false;
        int polls = 0;
        while (true) {
            if (cur == null) {
                Optional<Session> found = session != null ? finder.byId(session) : finder.find(true, skip);
                if (found.isEmpty()) {
                    if (!saidWaiting) {
                        status(session != null ? "no session '" + session + "' under " + finder.stateDir() + "; waiting"
                                : "no live Copilot session for " + root + " yet; waiting (Ctrl+C to stop)");
                        saidWaiting = true;
                    }
                    pause(pollMillis * pollsPerScan);
                    continue;
                }
                saidWaiting = false;
                if (previous != null && previous.session.id().equals(found.get().id())) {
                    cur = previous; // the same session again (resumed): go on from where it stopped
                    status("session " + cur.session.id() + " is live again");
                } else {
                    cur = new Followed(found.get());
                    sourceLine(found.get());
                }
                polls = 0;
            }
            SessionLog.Chunk chunk = cur.log.poll();
            if (chunk.restarted()) {
                status("the session log got shorter; reading it again from the start");
                cur.model = new ActivityModel(cur.session.cwd());
                cur.fresh = true;
            }
            List<Item> items = cur.model.acceptAll(chunk.events());
            if (cur.fresh) {
                printLast(items);
                cur.fresh = false;
            } else {
                printAll(items);
            }
            polls++;
            boolean ended = cur.model.ended();
            if (!ended && session == null && chunk.isEmpty() && polls % pollsPerScan == 0
                    && !SessionFinder.live(cur.session.dir())) {
                status("the CLI no longer holds session " + cur.session.id() + " (no shutdown event)");
                ended = true;
            }
            if (ended && session == null) {
                endedAt.put(cur.session.id(), cur.log.offset());
                previous = cur;
                cur = null;
                status("waiting for the next live session in " + root + " (Ctrl+C to stop)");
                saidWaiting = true;
                pause(pollMillis * pollsPerScan);
                continue;
            }
            pause(pollMillis);
        }
    }

    private static long sizeOf(Path file) {
        try {
            return Files.size(file);
        } catch (Exception e) {
            return 0;
        }
    }

    // ---- output ----

    private void sourceLine(Session s) {
        status("source: session log; session " + s.id() + (s.live() ? " (live)" : " (not running)")
                + (s.cwd() == null ? "" : " in " + s.cwd()));
    }

    private void printLast(List<Item> items) {
        List<Item> shown = items.stream().filter(this::shows).toList();
        int from = Math.max(0, shown.size() - last);
        shown.subList(from, shown.size()).forEach(this::print);
    }

    private void printAll(List<Item> items) {
        items.stream().filter(this::shows).forEach(this::print);
    }

    private boolean shows(Item item) {
        return renderer.shows(item) && (agent == null || item.agent() != null && item.agent().matches(agent));
    }

    private void print(Item item) {
        println(json ? write(item.toJson()) : renderer.line(item));
    }

    /** A line about the watch itself (which source, waiting): {@code -- ...} in text, kind {@code status} in JSON. */
    private void status(String text) {
        if (json) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("time", clock.now().toString());
            m.put("agent", null);
            m.put("kind", "status");
            m.put("tool", null);
            m.put("summary", text);
            m.put("ok", null);
            m.put("detail", null);
            println(write(m));
        } else {
            println(TextRenderer.ascii("-- " + text));
        }
    }

    private Map<String, Object> agentJson(Agent a, Instant until) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("label", a.label());
        m.put("name", a.name());
        m.put("displayName", a.displayName());
        m.put("model", a.model());
        m.put("state", a.state().word());
        m.put("toolCalls", a.toolCalls());
        m.put("startedAt", a.startedAt() == null ? null : a.startedAt().toString());
        var took = a.elapsed(until);
        m.put("millis", took == null ? null : took.toMillis());
        m.put("parent", a.parentKey() == null ? null : a.parentKey());
        return m;
    }

    private String write(Object value) {
        try {
            return jsonWriter.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw AisdlcException.internal("cannot write JSON: " + e.getOriginalMessage(), e);
        }
    }

    private void println(String line) {
        PrintWriter out = spec != null ? spec.commandLine().getOut() : new PrintWriter(System.out, true);
        out.print(line + "\n");
        out.flush();
    }

    private Path repoRoot() {
        if (repo != null) {
            return repo.toAbsolutePath().normalize();
        }
        Path cwd = Path.of("").toAbsolutePath();
        Path found = Git.findRepoRoot(cwd);
        return found != null ? found : cwd;
    }
}
