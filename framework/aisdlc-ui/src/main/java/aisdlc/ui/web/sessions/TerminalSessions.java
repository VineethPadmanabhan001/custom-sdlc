package aisdlc.ui.web.sessions;

import aisdlc.core.Config;
import aisdlc.runner.activity.PollScheduler;
import aisdlc.runner.activity.TerminalFeed;
import aisdlc.ui.RepoRegistry;
import aisdlc.ui.UiContext;
import aisdlc.ui.UiEngines;
import aisdlc.watch.HookFeed;
import aisdlc.watch.SessionFinder;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

/**
 * A repo's terminal sessions (D-060; section 10.3): the Copilot CLI sessions {@code SessionFinder.scan()} finds for it,
 * live ones first (B-4: the page calls {@code scan()} directly), and a {@link TerminalFeed} per session a page follows.
 *
 * <ul>
 *   <li>The Copilot folder is the repo's {@code watch.copilotHome}, else {@code COPILOT_HOME}, else
 *       {@code <user.home>/.copilot}: what {@code aisdlc watch} reads.</li>
 *   <li>With {@code watch.source: hooks}, or when no session log is found, the guard's hook feed is read instead, and
 *       the page says so. Its ID in URLs is {@value #HOOKS}.</li>
 *   <li>A session's ID in URLs is its folder name under {@code session-state}. Only the repo's own sessions are shown.</li>
 *   <li>A feed polls only while a page is subscribed (10.3). Nothing under the Copilot folder is written.</li>
 * </ul>
 */
@Component
public final class TerminalSessions implements DisposableBean {

    /** The URL ID of the hook feed. */
    public static final String HOOKS = "hooks";
    /** How many followed sessions are kept; the oldest is closed beyond it. */
    static final int MAX_FEEDS = 32;

    /** One session as the list shows it. */
    public record SessionRow(String id, String cwd, boolean live, String modified) {
    }

    private final UiEngines engines;
    private final UiContext context;
    private final Function<String, String> env;
    private final Map<String, TerminalFeed> feeds = new LinkedHashMap<>(16, 0.75f, true);

    @org.springframework.beans.factory.annotation.Autowired
    public TerminalSessions(UiEngines engines, UiContext context) {
        this(engines, context, System::getenv);
    }

    TerminalSessions(UiEngines engines, UiContext context, Function<String, String> env) {
        this.engines = engines;
        this.context = context;
        this.env = env;
    }

    /** The repo's {@code watch.source}: {@code auto}, {@code session-log} or {@code hooks}. */
    public String source(Path root) {
        return config(root).getString("watch.source", "auto").strip().toLowerCase(Locale.ROOT);
    }

    /** True when the repo reads the hook feed only ({@code watch.source: hooks}). */
    public boolean hooksOnly(Path root) {
        return HOOKS.equals(source(root));
    }

    /** The repo's sessions, live ones first, then the newest; none with {@code watch.source: hooks}. */
    public List<SessionFinder.Session> scan(Path root) {
        if (hooksOnly(root)) {
            return List.of();
        }
        return finder(root).scan();
    }

    /** The rows of the list. */
    public List<SessionRow> rows(Path root) {
        return scan(root).stream().map(s -> new SessionRow(idOf(s), s.cwd(), s.live(),
                s.modified() == null ? null : s.modified().toString())).toList();
    }

    /** The newest live session of the repo (<b>Watch it</b>, 6.3), if any. */
    public Optional<String> newestLive(Path root) {
        return scan(root).stream().filter(SessionFinder.Session::live).findFirst().map(TerminalSessions::idOf);
    }

    /** True when the guard's hook feed has lines for the repo. */
    public boolean hasHookFeed(Path root) {
        return new HookFeed(root).exists();
    }

    /** The URL ID of a session: its folder name. */
    public static String idOf(SessionFinder.Session s) {
        return s.dir().getFileName().toString();
    }

    /**
     * The feed of one of the repo's sessions, made on first use; empty when the repo has no such session. With
     * {@code watch.source: hooks}, every session is read from the hook feed.
     */
    public Optional<TerminalFeed> feed(RepoRegistry.Repo repo, String id) {
        if (id == null || id.isBlank()) {
            return Optional.empty();
        }
        Path root = repo.root();
        boolean hooks = hooksOnly(root);
        if (!hooks && !HOOKS.equals(id)) {
            Optional<SessionFinder.Session> s = finder(root).scan().stream().filter(x -> idOf(x).equals(id)).findFirst();
            if (s.isEmpty()) {
                return Optional.empty();
            }
            return Optional.of(cached(repo.id() + "/" + id, () -> TerminalFeed.session(s.get(),
                    context.settings().activityItems(), context.clock(), PollScheduler.system())));
        }
        String why = hooks ? "watch.source is hooks" : "no session log was found";
        return Optional.of(cached(repo.id() + "/" + HOOKS, () -> TerminalFeed.hooks(root, why,
                context.settings().activityItems(), context.clock(), PollScheduler.system())));
    }

    private TerminalFeed cached(String key, java.util.function.Supplier<TerminalFeed> make) {
        synchronized (feeds) {
            TerminalFeed f = feeds.get(key);
            if (f == null) {
                f = make.get();
                feeds.put(key, f);
                while (feeds.size() > MAX_FEEDS) {
                    String eldest = feeds.keySet().iterator().next();
                    feeds.remove(eldest).close();
                }
            }
            return f;
        }
    }

    /** Where the repo's Copilot session logs are: also for a finished agent run's steps (UI redesign, step 4). */
    public SessionFinder finder(Path root) {
        return new SessionFinder(SessionFinder.copilotHome(null, config(root).getString("watch.copilotHome"), env), root);
    }

    private Config config(Path root) {
        return engines.forRepo(root).config();
    }

    @Override
    public void destroy() {
        synchronized (feeds) {
            for (TerminalFeed f : feeds.values()) {
                f.close();
            }
            feeds.clear();
        }
    }
}
