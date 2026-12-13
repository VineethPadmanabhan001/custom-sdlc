package aisdlc.runner.activity;

import aisdlc.core.Clock;
import aisdlc.core.Json;
import aisdlc.watch.BuildLogFeed;
import aisdlc.watch.Item;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/**
 * The lines of a precheck or test build, as they are written (D-060, spec 10.4, 9.5): it follows the pointer
 * {@code .aisdlc/local/logs/current.json}, which 1b's {@code MavenBuild} writes while Maven runs, and the log it names.
 * That works whoever runs the build: the UI's own run, or the CLI holding the step.
 *
 * <p>Spec 10.4 names {@code BuildLog.follow(id, LineListener)}; 1b has no such class. The log's own growth is the only
 * thing visible from another process, so this follows it through {@link BuildLogFeed}, which {@code aisdlc watch}
 * uses for the same lines.
 *
 * <p>Every line comes out, each marked {@code important} by 1b 9.8's filter ({@code [ERROR]}, {@code Tests run:},
 * {@code BUILD}, the {@code --- } plugin headers; and the start and end of a build). The page shows the important ones
 * by default and all with <strong>Show all</strong>. Lines have sequence numbers, and the last {@code keep} are kept
 * for a subscriber who comes later. Polling runs only while someone is subscribed.
 */
public final class BuildFeed implements AutoCloseable {

    public static final long POLL_MILLIS = 500;
    public static final int DEFAULT_KEEP = 500;
    /** The label of every build line. */
    public static final String LABEL = "build";

    private static final Pattern START_OR_END =
            Pattern.compile("^[A-Za-z-]+( \\S+)? (started|finished)( \\(.*\\))?$");

    /** One line. {@code important} follows 1b 9.8. */
    public record Line(long seq, String time, String label, String text, boolean important) {

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("seq", seq);
            m.put("time", time);
            m.put("label", label);
            m.put("text", text);
            m.put("important", important);
            return m;
        }

        /** The SSE {@code build} event's data. */
        public String json() {
            return Json.compact(toMap());
        }
    }

    /** Gets each new line. Called with the feed's lock held: return at once. */
    public interface Listener {
        void line(Line line);
    }

    private final BuildLogFeed follow;
    private final Clock clock;
    private final int keep;
    private final PollGate gate;
    private final Object lock = new Object();
    private final Deque<Line> recent = new ArrayDeque<>();
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private long seq;

    public BuildFeed(Path repoRoot, int keep, Clock clock, PollScheduler scheduler) {
        this.keep = Math.max(1, keep);
        this.clock = clock;
        this.follow = new BuildLogFeed(repoRoot, true, this.keep, clock);
        this.gate = new PollGate(scheduler, POLL_MILLIS, this::pollNow);
    }

    public BuildFeed(Path repoRoot) {
        this(repoRoot, DEFAULT_KEEP, Clock.system(), PollScheduler.system());
    }

    /** Reads what the build wrote since the last read, now. Returns the new lines. */
    public List<Line> pollNow() {
        synchronized (lock) {
            List<Line> out = new ArrayList<>();
            for (Item item : follow.poll()) {
                String text = item.summary() == null ? "" : item.summary();
                boolean important = BuildLogFeed.interesting(text) || START_OR_END.matcher(text).matches();
                Line line = new Line(++seq, item.time().toString(), LABEL, text, important);
                recent.addLast(line);
                while (recent.size() > keep) {
                    recent.removeFirst();
                }
                out.add(line);
                for (Listener l : listeners) {
                    l.line(line);
                }
            }
            return out;
        }
    }

    /** The kept lines with a sequence number above {@code afterSeq}. */
    public List<Line> lines(long afterSeq) {
        synchronized (lock) {
            List<Line> out = new ArrayList<>();
            for (Line l : recent) {
                if (l.seq() > afterSeq) {
                    out.add(l);
                }
            }
            return out;
        }
    }

    /** Subscribes; the kept lines after {@code afterSeq} come first. The first subscriber starts the polling. */
    public Subscription subscribe(long afterSeq, Listener listener) {
        gate.acquire();
        try {
            pollNow();
            synchronized (lock) {
                for (Line l : lines(afterSeq)) {
                    listener.line(l);
                }
                listeners.add(listener);
            }
        } catch (RuntimeException e) {
            gate.release();
            throw e;
        }
        AtomicBoolean closed = new AtomicBoolean();
        return () -> {
            if (closed.compareAndSet(false, true)) {
                listeners.remove(listener);
                gate.release();
            }
        };
    }

    public boolean polling() {
        return gate.running();
    }

    public int subscribers() {
        return gate.holders();
    }

    @Override
    public void close() {
        while (gate.holders() > 0) {
            gate.release();
        }
    }
}
