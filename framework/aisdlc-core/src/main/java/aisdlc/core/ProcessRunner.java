package aisdlc.core;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongConsumer;

/**
 * Starts an external process (Maven, git push and fetch, the Copilot CLI). Code that starts such a process goes through
 * this interface, and tests pass a fake: it has one method, so a lambda will do. {@link #system()} is the real one.
 *
 * <p>Rules every run follows (spec section 1):
 * <ul>
 *   <li>There is always a timeout. On timeout the whole process tree is killed (descendants first, then the process)
 *       and the result says {@code timedOut}.</li>
 *   <li>Output goes line by line to the log file (if any), flushed per line, and to the listener (if any), while the
 *       process runs.</li>
 *   <li>Output is never held without a limit: the result keeps only the last {@code tailLines} lines, and a line longer
 *       than {@link #MAX_LINE_CHARS} is cut.</li>
 *   <li>Standard input is closed. A process that cannot be started gives a result with {@code startError}, not an
 *       exception.</li>
 * </ul>
 */
@FunctionalInterface
public interface ProcessRunner {

    /** Longest line kept; the rest of a longer line is dropped. */
    int MAX_LINE_CHARS = 8192;
    /** How many of the last output lines a result keeps unless the request says otherwise. */
    int DEFAULT_TAIL_LINES = 200;

    Result run(Request request);

    /** The real runner. */
    static ProcessRunner system() {
        return SystemProcessRunner.INSTANCE;
    }

    /**
     * What to run. {@code env} entries are added to the inherited environment; a null value removes the variable.
     * {@code mergeStderr} true (the default) sends standard error into the same stream, as one build log; false keeps it
     * apart, in {@link Result#err()}.
     */
    record Request(List<String> command, Path workDir, Map<String, String> env, Duration timeout, Path logFile,
                   LineListener listener, boolean mergeStderr, int tailLines, LongConsumer onStart) {

        public Request {
            if (command == null || command.isEmpty()) {
                throw new IllegalArgumentException("command is empty");
            }
            if (timeout == null || timeout.isZero() || timeout.isNegative()) {
                throw new IllegalArgumentException("a process run needs a timeout");
            }
            command = List.copyOf(command);
            env = env == null ? Map.of() : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(env));
            tailLines = Math.max(1, tailLines);
        }

        /** A run with no extra environment, no log, no listener, stderr merged, the default tail. */
        public static Request of(List<String> command, Path workDir, Duration timeout) {
            return new Request(command, workDir, Map.of(), timeout, null, null, true, DEFAULT_TAIL_LINES, null);
        }

        public Request withEnv(String name, String value) {
            Map<String, String> m = new LinkedHashMap<>(env);
            m.put(name, value);
            return new Request(command, workDir, m, timeout, logFile, listener, mergeStderr, tailLines, onStart);
        }

        public Request withEnv(Map<String, String> more) {
            Map<String, String> m = new LinkedHashMap<>(env);
            m.putAll(more);
            return new Request(command, workDir, m, timeout, logFile, listener, mergeStderr, tailLines, onStart);
        }

        /** The log file the output is streamed to (parent folders are created; an old file is replaced). */
        public Request withLog(Path file) {
            return new Request(command, workDir, env, timeout, file, listener, mergeStderr, tailLines, onStart);
        }

        public Request withListener(LineListener l) {
            return new Request(command, workDir, env, timeout, logFile, l, mergeStderr, tailLines, onStart);
        }

        /** Keeps standard error apart from standard output. */
        public Request separateStderr() {
            return new Request(command, workDir, env, timeout, logFile, listener, false, tailLines, onStart);
        }

        public Request withTailLines(int n) {
            return new Request(command, workDir, env, timeout, logFile, listener, mergeStderr, n, onStart);
        }

        /** Called with the process ID once the process has started (for {@code current.json} and the mechanical marker). */
        public Request withOnStart(LongConsumer c) {
            return new Request(command, workDir, env, timeout, logFile, listener, mergeStderr, tailLines, c);
        }
    }

    /**
     * What came back. {@code out} and {@code err} hold the last lines (joined with LF); {@code err} is empty when stderr
     * was merged. {@code exitCode} is -1 when the process did not start or was killed on timeout.
     */
    record Result(int exitCode, boolean timedOut, String startError, long durationMs, String out, String err,
                  long lineCount) {

        /** True when the process ran, did not time out and exited with 0. */
        public boolean ok() {
            return startError == null && !timedOut && exitCode == 0;
        }

        /** The process could not be started (no such program, no such folder). */
        public boolean notStarted() {
            return startError != null;
        }

        /** Output lines (stdout, or the merged stream) as a list. */
        public List<String> outLines() {
            return out.isEmpty() ? List.of() : new ArrayList<>(List.of(out.split("\n", -1)));
        }

        // ---- for fakes in tests ----

        public static Result of(int exitCode, String out) {
            return new Result(exitCode, false, null, 0, out == null ? "" : out, "", out == null || out.isEmpty() ? 0 : out.split("\n", -1).length);
        }

        public static Result of(int exitCode, String out, String err) {
            return new Result(exitCode, false, null, 0, out == null ? "" : out, err == null ? "" : err, 0);
        }

        public static Result success(String out) {
            return of(0, out);
        }

        public static Result timeout(String out) {
            return new Result(-1, true, null, 0, out == null ? "" : out, "", 0);
        }

        public static Result notStarted(String reason) {
            return new Result(-1, false, reason, 0, "", "", 0);
        }
    }
}
