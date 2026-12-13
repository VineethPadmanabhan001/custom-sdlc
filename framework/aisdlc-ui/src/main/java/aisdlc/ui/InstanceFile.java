package aisdlc.ui;

import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.core.UserHome;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * {@code <user home>/ui/instance.json}, the running UI's record (section 3): {@code { "pid", "port", "version",
 * "startedAt" }}. Written once the server listens; removed at a clean shutdown. A launch that finds a live instance hands
 * over to it (8.5); a stale one, whose process is gone, is removed and the launch goes on.
 */
public final class InstanceFile {

    /** The record. {@code startedAt} is ISO-8601 UTC. */
    @JsonPropertyOrder({"pid", "port", "version", "startedAt"})
    public record Instance(long pid, int port, String version, String startedAt) { }

    /** Whether a recorded instance is still running. Tests pass their own. */
    @FunctionalInterface
    public interface Liveness {
        boolean alive(Instance instance);

        /**
         * The process is alive, and its port takes a connection on 127.0.0.1. The second check matters on Windows, where a
         * process ID is soon reused: a stale file naming a reused ID must not send the browser to a dead port.
         */
        static Liveness system() {
            return i -> processAlive(i.pid()) && portAnswers(i.port());
        }
    }

    private final Path file;

    public InstanceFile(UserHome home) {
        this.file = home.uiInstanceFile();
    }

    public Path path() {
        return file;
    }

    /** The record, or empty when there is none or it cannot be read. */
    public Optional<Instance> read() {
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try {
            Instance i = Json.read(file, Instance.class);
            return i.pid() > 0 && i.port() > 0 ? Optional.of(i) : Optional.empty();
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    public void write(Instance instance) {
        TextFiles.writeAtomic(file, Json.pretty(instance) + "\n");
    }

    /** Removes the file whatever it holds: a stale or unreadable record. */
    public boolean remove() {
        try {
            return Files.deleteIfExists(file);
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * Removes the file only while it names this process, so a UI that stops late never removes a newer instance's
     * record.
     */
    public boolean removeIfOwnedBy(long pid) {
        Optional<Instance> current = read();
        if (current.isPresent() && current.get().pid() == pid) {
            return remove();
        }
        return false;
    }

    static boolean processAlive(long pid) {
        return ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false);
    }

    static boolean portAnswers(int port) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), port), 2000);
            return true;
        } catch (IOException e) {
            return false;
        }
    }
}
