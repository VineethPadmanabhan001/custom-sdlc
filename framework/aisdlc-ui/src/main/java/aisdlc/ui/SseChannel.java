package aisdlc.ui;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * One server-sent-events stream with any number of subscribers (section 10.5): emitters with no timeout, dropped on
 * disconnect; one JSON line per event, which the caller writes with the jar's {@code Json.compact}; an {@code id} per
 * event when the caller gives one; a comment line as the heartbeat ({@link SseChannels} sends it every 15 s).
 *
 * <p>{@link #subscribe} runs the caller's replay (the events after {@code Last-Event-ID}, or a snapshot) for the new
 * subscriber alone, under the channel's lock, so no broadcast falls between the replay and the live events.
 *
 * <p>Never put a token in an event (section 1).
 */
public final class SseChannel {

    /** Sends events to one subscriber. */
    @FunctionalInterface
    public interface Sink {
        /**
         * @param id    the SSE {@code id}, or null for none
         * @param event the SSE {@code event} name
         * @param json  one line of JSON
         */
        void send(String id, String event, String json) throws IOException;
    }

    private final String name;
    private final List<SseEmitter> emitters = new CopyOnWriteArrayList<>();
    private final Object lock = new Object();

    SseChannel(String name) {
        this.name = name;
    }

    public String name() {
        return name;
    }

    /** A new subscriber. {@code replay} sends what this subscriber alone should get first; it may be null. */
    public SseEmitter subscribe(Consumer<Sink> replay) {
        SseEmitter emitter = new SseEmitter(0L); // no timeout (10.5)
        emitter.onCompletion(() -> emitters.remove(emitter));
        emitter.onTimeout(() -> emitters.remove(emitter));
        emitter.onError(e -> emitters.remove(emitter));
        synchronized (lock) {
            if (replay != null) {
                try {
                    replay.accept((id, event, json) -> send(emitter, id, event, json));
                } catch (RuntimeException e) {
                    emitter.completeWithError(e);
                    return emitter;
                }
            }
            emitters.add(emitter);
        }
        return emitter;
    }

    /**
     * Sends one event to every subscriber; a subscriber that cannot take it is dropped.
     *
     * @throws IllegalArgumentException when {@code json} holds a line break, which would end the event early
     */
    public void broadcast(String id, String event, String json) {
        requireOneLine(json);
        synchronized (lock) {
            for (SseEmitter e : emitters) {
                try {
                    send(e, id, event, json);
                } catch (IOException | RuntimeException ex) {
                    drop(e);
                }
            }
        }
    }

    /** The heartbeat: a comment line to every subscriber, which keeps the stream open. */
    public void heartbeat() {
        synchronized (lock) {
            for (SseEmitter e : emitters) {
                try {
                    e.send(SseEmitter.event().comment("keep-alive"));
                } catch (IOException | RuntimeException ex) {
                    drop(e);
                }
            }
        }
    }

    public int subscribers() {
        return emitters.size();
    }

    /** Ends every stream: at shutdown, so no open request holds the server. */
    public void close() {
        synchronized (lock) {
            for (SseEmitter e : emitters) {
                try {
                    e.complete();
                } catch (RuntimeException ex) {
                    // already gone
                }
            }
            emitters.clear();
        }
    }

    private void drop(SseEmitter e) {
        emitters.remove(e);
        try {
            e.complete();
        } catch (RuntimeException ex) {
            // already gone
        }
    }

    private static void requireOneLine(String json) {
        if (json == null || json.indexOf('\n') >= 0 || json.indexOf('\r') >= 0) {
            throw new IllegalArgumentException("SSE data must be one line of JSON");
        }
    }

    private static void send(SseEmitter emitter, String id, String event, String json) throws IOException {
        requireOneLine(json);
        SseEmitter.SseEventBuilder b = SseEmitter.event();
        if (id != null) {
            b.id(id);
        }
        emitter.send(b.name(event).data(json, MediaType.TEXT_PLAIN));
    }
}
