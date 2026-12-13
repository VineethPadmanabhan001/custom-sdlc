package aisdlc.ui;

import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.stereotype.Component;

/**
 * Stopping the UI (section 8.6), by <b>Stop the UI</b> ({@code POST /shutdown}) or Ctrl+C in its window, which closes the
 * application context. The steps run once, in this order:
 * <ol>
 *   <li>every waiting permission request gets {@code USER_NOT_AVAILABLE} ({@link WaitingApprovals});</li>
 *   <li>running sessions are left; the engine client stops, which ends the CLI child ({@link EngineClient});</li>
 *   <li>{@code instance.json} is removed, if it still names this process.</li>
 * </ol>
 * The open streams are ended too, so no open request holds the server. An open agent step stays open; <b>Resume</b> picks
 * it up after the next start (6.4).
 */
@Component
public class UiShutdown implements ApplicationListener<ContextClosedEvent> {

    private static final Logger LOG = LoggerFactory.getLogger(UiShutdown.class);

    private final UiContext context;
    private final WaitingApprovals approvals;
    private final ObjectProvider<EngineClient> engine;
    private final SseChannels streams;
    private final InstanceFile instance;
    private final AtomicBoolean done = new AtomicBoolean();

    public UiShutdown(UiContext context, WaitingApprovals approvals, ObjectProvider<EngineClient> engine,
                      SseChannels streams) {
        this.context = context;
        this.approvals = approvals;
        this.engine = engine;
        this.streams = streams;
        this.instance = new InstanceFile(context.home());
    }

    /** Runs the steps, once. Later calls do nothing. */
    public void stop() {
        if (!done.compareAndSet(false, true)) {
            return;
        }
        int answered = approvals.answerAllNotAvailable();
        if (answered > 0) {
            LOG.info("shutdown: {} waiting permission request(s) answered USER_NOT_AVAILABLE", answered);
        }
        try {
            engine.ifAvailable(EngineClient::stop);
        } catch (RuntimeException e) {
            LOG.warn("shutdown: the engine client did not stop cleanly: {}", e.getMessage());
        }
        streams.closeAll();
        instance.removeIfOwnedBy(ProcessHandle.current().pid());
        LOG.info("shutdown: done");
    }

    public boolean stopped() {
        return done.get();
    }

    /**
     * {@code POST /shutdown}: the steps now, then the process ends on another thread, a moment later, so the answer that
     * says the UI stopped reaches the browser first.
     */
    public void stopAndExit(ConfigurableApplicationContext applicationContext) {
        stop();
        Thread t = new Thread(() -> {
            try {
                Thread.sleep(300);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            context.exit().exit(applicationContext);
        }, "aisdlc-ui-exit");
        t.setDaemon(false);
        t.start();
    }

    /** Ctrl+C, or the context closing for any other reason. */
    @Override
    public void onApplicationEvent(ContextClosedEvent event) {
        stop();
    }
}
