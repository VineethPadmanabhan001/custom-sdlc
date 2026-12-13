package aisdlc.runner;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

/**
 * Keeps every log line of the {@code aisdlc} loggers while open (the runner logs through {@code System.Logger}, which
 * goes to {@code java.util.logging} outside Spring), so a test can scan them for a secret (section 1).
 */
public final class LogCapture implements AutoCloseable {

    private final Logger logger;
    private final Level before;
    private final List<String> lines = new CopyOnWriteArrayList<>();
    private final Handler handler;

    public LogCapture() {
        this("aisdlc");
    }

    /** Captures the named logger and those below it. */
    public LogCapture(String name) {
        this.logger = Logger.getLogger(name);
        this.before = logger.getLevel();
        SimpleFormatter format = new SimpleFormatter();
        this.handler = new Handler() {
            @Override
            public void publish(LogRecord r) {
                String text = format.formatMessage(r);
                lines.add(r.getLevel() + " " + r.getLoggerName() + ": " + text
                        + (r.getThrown() == null ? "" : " " + r.getThrown()));
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        handler.setLevel(Level.ALL);
        logger.setLevel(Level.ALL);
        logger.addHandler(handler);
    }

    /** The lines so far. */
    public List<String> lines() {
        return List.copyOf(lines);
    }

    /** Every line, one per line. */
    public String text() {
        return String.join("\n", lines);
    }

    @Override
    public void close() {
        logger.removeHandler(handler);
        logger.setLevel(before);
    }
}
