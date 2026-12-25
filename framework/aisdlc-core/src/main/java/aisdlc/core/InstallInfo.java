package aisdlc.core;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * {@code <user home>\install.json} (1b spec 6.10): what setup and update installed. Written by them; read by doctor, the
 * probe, and in slice 1c by the UI and the runner (stable jar, platform home, plugin folders, CLI path). It was
 * {@code aisdlc.install.InstallRecord} in 1b; slice 1c moved it here (1c spec section 15), unchanged in its file form.
 */
@JsonPropertyOrder({"schema", "version", "platformHome", "jar", "installedAt", "source", "team", "plugins", "copilot", "cloneDir"})
public class InstallInfo {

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
    /**
     * The folder the developer chose for the clones aisdlc makes of other repos ({@code setup --clone-dir}; D-090). Absent:
     * each clone goes beside the repo it is made for.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public String cloneDir;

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

    /** Reads {@code <user home>\install.json}, or returns null when there is none or it cannot be read. */
    public static InstallInfo read(UserHome home) {
        return read(home.installJson());
    }

    /** Reads the file, or returns null when there is none or it cannot be read. */
    public static InstallInfo read(Path file) {
        if (!Files.isRegularFile(file)) {
            return null;
        }
        try {
            InstallInfo r = Json.read(file, InstallInfo.class);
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

    // ---- typed views for the UI and the runner (slice 1c); Jackson reads and writes the fields only ----

    /** The stable jar the hooks and guards name ({@code jar}; O-11, O-75), or null when none is recorded. */
    public Path stableJarPath() {
        return pathOf(jar);
    }

    /** The platform home of the installed version ({@code platformHome}), or null when none is recorded. */
    public Path platformHomePath() {
        return pathOf(platformHome);
    }

    /**
     * The rendered plugin folders, in file order: the platform's, then the team kit's (O-59). Entries with no folder are
     * left out.
     */
    public List<Path> pluginFolders() {
        List<Path> out = new ArrayList<>();
        if (plugins != null) {
            for (Plugin p : plugins) {
                Path folder = p == null ? null : pathOf(p.folder);
                if (folder != null) {
                    out.add(folder);
                }
            }
        }
        return out;
    }

    /** The Copilot CLI setup found ({@code copilot.path}), or null when none is recorded. */
    public Path cliPath() {
        return copilot == null ? null : pathOf(copilot.path);
    }

    /** The folder for clones of other repos ({@code cloneDir}), or null when clones go beside the repo. */
    public Path cloneDirPath() {
        Path p = pathOf(cloneDir);
        return p == null || !p.isAbsolute() ? null : p;
    }

    private static Path pathOf(String s) {
        return s == null || s.isBlank() ? null : Path.of(s.trim());
    }
}
