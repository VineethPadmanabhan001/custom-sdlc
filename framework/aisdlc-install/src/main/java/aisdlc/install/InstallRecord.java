package aisdlc.install;

import aisdlc.core.Json;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** {@code <user home>\install.json} (spec 6.10): what setup and update installed. Written by them, read by doctor. */
@JsonPropertyOrder({"schema", "version", "platformHome", "jar", "installedAt", "source", "team", "plugins", "copilot"})
public class InstallRecord {

    public static final int SCHEMA = 1;
    public static final String SOURCE_IMAGE = "image";
    public static final String SOURCE_FROM = "from";
    public static final String SOURCE_MAVEN = "maven";
    public static final String MODE_INSTALLED = "installed";
    public static final String MODE_DIRECTORY_SETTINGS = "directory-settings";

    public int schema = SCHEMA;
    public String version;
    public String platformHome;
    public String jar;
    public String installedAt;
    public String source;
    public Team team;
    public List<Plugin> plugins = new ArrayList<>();
    public Copilot copilot;

    /** The team kit; {@code tag} and {@code commit} are what is checked out. */
    @JsonPropertyOrder({"name", "dir", "repo", "tag", "commit", "plugin"})
    public static class Team {
        public String name;
        public String dir;
        public String repo;
        public String tag;
        public String commit;
        public String plugin;
    }

    /**
     * One rendered plugin. {@code mode} is {@code installed} or {@code directory-settings} (the fallback when
     * {@code plugin install} failed). {@code deprecated} is the CLI's own notice that local installs are deprecated
     * (Q-042), present only when the CLI printed one.
     */
    @JsonPropertyOrder({"name", "folder", "mode", "at", "deprecated"})
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class Plugin {
        public String name;
        public String folder;
        public String mode;
        public String at;
        public String deprecated;
    }

    @JsonPropertyOrder({"path", "version"})
    public static class Copilot {
        public String path;
        public String version;
    }

    public Plugin plugin(String name) {
        for (Plugin p : plugins) {
            if (name.equals(p.name)) {
                return p;
            }
        }
        return null;
    }

    /** Replaces the entry of the same name, or adds one. */
    public void putPlugin(Plugin plugin) {
        for (int i = 0; i < plugins.size(); i++) {
            if (plugin.name.equals(plugins.get(i).name)) {
                plugins.set(i, plugin);
                return;
            }
        }
        plugins.add(plugin);
    }

    /** Reads the file, or returns null when there is none or it cannot be read. */
    public static InstallRecord read(Path file) {
        if (!Files.isRegularFile(file)) {
            return null;
        }
        try {
            InstallRecord r = Json.read(file, InstallRecord.class);
            if (r.plugins == null) {
                r.plugins = new ArrayList<>();
            }
            return r;
        } catch (RuntimeException e) {
            return null;
        }
    }

    public void write(Path file) {
        Json.write(file, this);
    }
}
