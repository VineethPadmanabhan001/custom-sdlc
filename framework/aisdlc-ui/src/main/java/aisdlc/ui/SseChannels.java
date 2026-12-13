package aisdlc.ui;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

/**
 * Makes {@link SseChannel}s and sends their heartbeat: a comment line every 15 s (section 10.5), from one daemon thread.
 * At shutdown every stream is ended.
 */
@Component
public final class SseChannels implements DisposableBean {

    public static final Duration HEARTBEAT = Duration.ofSeconds(15);

    private final List<SseChannel> channels = new CopyOnWriteArrayList<>();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "aisdlc-sse-heartbeat");
        t.setDaemon(true);
        return t;
    });

    public SseChannels() {
        long s = HEARTBEAT.toSeconds();
        timer.scheduleAtFixedRate(this::heartbeatAll, s, s, TimeUnit.SECONDS);
    }

    /** A new channel, with a heartbeat until {@link #remove} or shutdown. */
    public SseChannel create(String name) {
        SseChannel c = new SseChannel(name);
        channels.add(c);
        return c;
    }

    /** Ends the channel's streams and stops its heartbeat. */
    public void remove(SseChannel channel) {
        channels.remove(channel);
        channel.close();
    }

    /** One heartbeat on every channel. The timer calls it; tests call it directly. */
    public void heartbeatAll() {
        for (SseChannel c : channels) {
            c.heartbeat();
        }
    }

    /** Ends every stream. */
    public void closeAll() {
        for (SseChannel c : channels) {
            c.close();
        }
    }

    @Override
    public void destroy() {
        timer.shutdownNow();
        closeAll();
    }
}
