package aisdlc.core;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/** The real {@link ProcessRunner}: {@link ProcessBuilder}, reader threads, a timeout, and a tree kill. */
public final class SystemProcessRunner implements ProcessRunner {

    static final SystemProcessRunner INSTANCE = new SystemProcessRunner();

    public SystemProcessRunner() {
    }

    @Override
    public Result run(Request r) {
        long started = System.nanoTime();
        ProcessBuilder pb = new ProcessBuilder(r.command());
        if (r.workDir() != null) {
            pb.directory(r.workDir().toFile());
        }
        pb.redirectErrorStream(r.mergeStderr());
        for (Map.Entry<String, String> e : r.env().entrySet()) {
            if (e.getValue() == null) {
                pb.environment().remove(e.getKey());
            } else {
                pb.environment().put(e.getKey(), e.getValue());
            }
        }
        Log log = Log.open(r.logFile());
        Process p;
        try {
            p = pb.start();
        } catch (IOException | RuntimeException e) {
            log.close();
            return Result.notStarted(String.valueOf(e.getMessage()));
        }
        try {
            p.getOutputStream().close();
        } catch (IOException e) {
            // ignore: the process may already be gone
        }
        if (r.onStart() != null) {
            try {
                r.onStart().accept(p.pid());
            } catch (RuntimeException e) {
                // a faulty callback must not stop the run
            }
        }
        AtomicLong lines = new AtomicLong();
        Tail out = new Tail(r.tailLines());
        Tail err = new Tail(r.tailLines());
        Thread outThread = reader(p.getInputStream(), out, log, r.listener(), lines, "aisdlc-out");
        Thread errThread = r.mergeStderr() ? null : reader(p.getErrorStream(), err, log, r.listener(), lines, "aisdlc-err");
        boolean timedOut = false;
        int exit;
        try {
            if (!p.waitFor(r.timeout().toMillis(), TimeUnit.MILLISECONDS)) {
                timedOut = true;
                killTree(p);
            }
            exit = timedOut ? -1 : p.exitValue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            killTree(p);
            timedOut = true;
            exit = -1;
        }
        join(outThread, p.getInputStream());
        if (errThread != null) {
            join(errThread, p.getErrorStream());
        }
        log.close();
        long ms = (System.nanoTime() - started) / 1_000_000;
        return new Result(exit, timedOut, null, ms, out.text(), err.text(), lines.get());
    }

    private static void killTree(Process p) {
        ProcessHandle handle = p.toHandle();
        handle.descendants().forEach(ProcessHandle::destroyForcibly);
        handle.destroyForcibly();
        try {
            p.waitFor(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void join(Thread t, InputStream stream) {
        try {
            t.join(5000);
            if (t.isAlive()) {
                // a grandchild still holds the pipe; give up on the rest of the output
                try {
                    stream.close();
                } catch (IOException e) {
                    // ignore
                }
                t.join(1000);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static Thread reader(InputStream in, Tail tail, Log log, LineListener listener, AtomicLong count, String name) {
        Thread t = new Thread(() -> {
            try (BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                StringBuilder sb = new StringBuilder();
                boolean any = false;
                int c;
                while ((c = br.read()) != -1) {
                    if (c == '\n') {
                        emit(sb, tail, log, listener, count);
                        sb.setLength(0);
                        any = false;
                    } else {
                        any = true;
                        if (sb.length() < MAX_LINE_CHARS) {
                            sb.append((char) c);
                        }
                    }
                }
                if (any) {
                    emit(sb, tail, log, listener, count);
                }
            } catch (IOException e) {
                // the stream was closed (kill or give-up): stop reading
            }
        }, name);
        t.setDaemon(true);
        t.start();
        return t;
    }

    private static void emit(StringBuilder sb, Tail tail, Log log, LineListener listener, AtomicLong count) {
        int len = sb.length();
        if (len > 0 && sb.charAt(len - 1) == '\r') {
            sb.setLength(len - 1);
        }
        String line = sb.toString();
        count.incrementAndGet();
        tail.add(line);
        log.write(line);
        if (listener != null) {
            try {
                listener.line(line);
            } catch (RuntimeException e) {
                // a faulty listener must not stop the run
            }
        }
    }

    /** The last N lines. */
    private static final class Tail {
        private final int max;
        private final Deque<String> lines = new ArrayDeque<>();

        Tail(int max) {
            this.max = max;
        }

        synchronized void add(String line) {
            if (lines.size() == max) {
                lines.removeFirst();
            }
            lines.addLast(line);
        }

        synchronized String text() {
            return String.join("\n", lines);
        }
    }

    /** The log file, written and flushed line by line. */
    private static final class Log {
        private final BufferedWriter writer;

        private Log(BufferedWriter writer) {
            this.writer = writer;
        }

        static Log open(Path file) {
            if (file == null) {
                return new Log(null);
            }
            try {
                Path parent = file.toAbsolutePath().getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }
                return new Log(Files.newBufferedWriter(file, StandardCharsets.UTF_8));
            } catch (IOException e) {
                return new Log(null);
            }
        }

        synchronized void write(String line) {
            if (writer == null) {
                return;
            }
            try {
                writer.write(line);
                writer.write('\n');
                writer.flush();
            } catch (IOException e) {
                // the log is a convenience; keep running
            }
        }

        synchronized void close() {
            if (writer != null) {
                try {
                    writer.close();
                } catch (IOException e) {
                    // ignore
                }
            }
        }
    }
}
