package aisdlc.install;

import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The running UI's record, {@code <user home>/ui/instance.json} ({@code { "pid", "port", "version", "startedAt" }}; 1c
 * spec section 3). {@code update} refuses while its process is alive (14.3, O-94), and {@code doctor} shows it (14.4). The
 * UI jar writes the file; this reads it, with no UI class (the tool jar holds no Spring).
 */
record UiInstance(long pid, int port, String version, String startedAt) {

    /** The record, or null when there is none, or it cannot be read. */
    static UiInstance read(Path file) {
        if (file == null || !Files.isRegularFile(file)) {
            return null;
        }
        try {
            JsonNode n = Json.readTree(file);
            long pid = n.path("pid").asLong(0);
            if (pid <= 0) {
                return null;
            }
            return new UiInstance(pid, n.path("port").asInt(0), n.path("version").asText(""), n.path("startedAt").asText(""));
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** The record of {@code env}'s user home, when its process is alive; else null (no file, or a stale one). */
    static UiInstance running(InstallEnvironment env) {
        UiInstance i = read(env.userHome().uiInstanceFile());
        return i != null && env.processes().isAlive(i.pid()) ? i : null;
    }
}
