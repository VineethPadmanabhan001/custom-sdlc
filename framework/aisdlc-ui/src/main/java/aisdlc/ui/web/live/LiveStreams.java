package aisdlc.ui.web.live;

import aisdlc.ui.SseChannel;
import aisdlc.ui.SseChannels;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * The live streams of the screens (sections 9.5, 10.3, 10.5): one {@link Stream} per subscriber, because each gets its
 * own replay ({@code Last-Event-ID}) and its own filter (one agent).
 *
 * <p>Each stream is a channel of WP33's {@link SseChannels} with one subscriber, so it gets the same event format and the
 * 15 s heartbeat, and ends at shutdown. Events are queued and written in order on a pool thread: the activity, the build
 * feed and the runner call their listeners under a lock or on their one event thread, and must not wait for a slow
 * browser. When the browser goes away (the emitter completes or fails, or a write fails), the stream closes what it was
 * given with {@link Stream#onClose}: its subscriptions to the activity, the feeds and the runner's events, so a terminal
 * session's polling stops with its last page (10.3).
 */
@Component
public final class LiveStreams implements DisposableBean {

    private final SseChannels channels;
    private final AtomicInteger number = new AtomicInteger();
    private final ExecutorService pool = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "aisdlc-live-sse");
        t.setDaemon(true);
        return t;
    });

    public LiveStreams(SseChannels channels) {
        this.channels = channels;
    }

    /** A new stream, with its emitter for the controller to return. */
    public Stream open() {
        return new Stream(channels.create("live-" + number.incrementAndGet()));
    }

    @Override
    public void destroy() {
        pool.shutdownNow();
    }

    /** One subscriber's stream. */
    public final class Stream implements AutoCloseable {

        private final SseChannel channel;
        private final SseEmitter emitter;
        private final Queue<String[]> queue = new ConcurrentLinkedQueue<>();
        private final AtomicBoolean scheduled = new AtomicBoolean();
        private final AtomicBoolean closed = new AtomicBoolean();
        private final List<AutoCloseable> closers = new CopyOnWriteArrayList<>();

        private Stream(SseChannel channel) {
            this.channel = channel;
            this.emitter = channel.subscribe(null);
            emitter.onCompletion(this::close);
            emitter.onTimeout(this::close);
            emitter.onError(e -> close());
        }

        /** What the controller returns. */
        public SseEmitter emitter() {
            return emitter;
        }

        /**
         * Queues one event. Returns at once; safe from any thread.
         *
         * @param id    the SSE {@code id} (an item's sequence number), or null
         * @param event the event name
         * @param json  one line of JSON, written with the jar's {@code Json.compact}
         */
        public void send(String id, String event, String json) {
            if (closed.get() || json == null) {
                return;
            }
            queue.add(new String[] {id, event, json});
            schedule();
        }

        /** Closed with the stream, at once if it is closed already. */
        public void onClose(AutoCloseable closer) {
            if (closer == null) {
                return;
            }
            closers.add(closer);
            if (closed.get() && closers.remove(closer)) {
                quietly(closer);
            }
        }

        public boolean closed() {
            return closed.get();
        }

        @Override
        public void close() {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            for (AutoCloseable c : List.copyOf(closers)) {
                closers.remove(c);
                quietly(c);
            }
            queue.clear();
            channels.remove(channel);
        }

        private void schedule() {
            if (!scheduled.compareAndSet(false, true)) {
                return;
            }
            try {
                pool.execute(this::drain);
            } catch (RejectedExecutionException e) {
                scheduled.set(false);
                close(); // shutting down
            }
        }

        private void drain() {
            try {
                String[] e;
                while (!closed.get() && (e = queue.poll()) != null) {
                    try {
                        channel.broadcast(e[0], e[1], e[2]);
                    } catch (RuntimeException ex) {
                        // not one line of JSON: dropped
                    }
                    if (channel.subscribers() == 0) {
                        close(); // the browser went away
                        return;
                    }
                }
            } finally {
                scheduled.set(false);
                if (!closed.get() && !queue.isEmpty()) {
                    schedule();
                }
            }
        }

        private void quietly(AutoCloseable c) {
            try {
                c.close();
            } catch (Exception ex) {
                // the stream ends anyway
            }
        }
    }
}
