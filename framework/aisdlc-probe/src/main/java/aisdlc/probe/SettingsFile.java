package aisdlc.probe;

import aisdlc.core.AisdlcException;
import aisdlc.core.Config;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * {@code <user home>\platform.local.yaml}, the probe layer of the configuration (O-10): probe keys only. {@link #write}
 * merges the new settings into what is there and leaves other entries alone, so a second run that settles fewer checks
 * does not undo the first.
 */
public final class SettingsFile {

    private SettingsFile() {
    }

    /** True when {@code key} may be written to the file: one of {@link Config#PROBE_KEYS} or under a prefix of {@link Config#PROBE_PREFIXES}. */
    public static boolean isProbeKey(String key) {
        if (Config.PROBE_KEYS.contains(key)) {
            return true;
        }
        for (String p : Config.PROBE_PREFIXES) {
            if (key.startsWith(p) && key.length() > p.length()) {
                return true;
            }
        }
        return false;
    }

    /** The settings that differ from what the file holds now (so a repeated run reports no change). */
    public static Map<String, String> changes(Path file, Map<String, String> settings) {
        Map<String, Object> existing = read(file);
        Map<String, String> changed = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : settings.entrySet()) {
            Object now = get(existing, e.getKey());
            if (now == null || !String.valueOf(now).equals(e.getValue())) {
                changed.put(e.getKey(), e.getValue());
            }
        }
        return changed;
    }

    /**
     * Writes the settings. The file is read first; one that cannot be read is left as it is and the call fails, so a
     * hand edit is never replaced by a guess.
     */
    public static void write(Path file, Map<String, String> settings, String stamp) {
        if (settings.isEmpty()) {
            return;
        }
        Map<String, Object> tree = read(file);
        for (Map.Entry<String, String> e : settings.entrySet()) {
            if (!isProbeKey(e.getKey())) {
                throw AisdlcException.internal("not a probe key: " + e.getKey());
            }
            put(tree, e.getKey(), e.getValue());
        }
        TextFiles.writeAtomic(file, "# Written by aisdlc doctor --probe (run " + stamp + "). Probe keys only; Config reads this file right above"
                + " platform.yaml.\n# Delete a line to go back to the platform's value, or run the probe again.\n" + Json.toYaml(tree));
    }

    private static Map<String, Object> read(Path file) {
        if (!Files.isRegularFile(file)) {
            return new LinkedHashMap<>();
        }
        return Json.readYamlMap(file);
    }

    private static Object get(Map<String, Object> tree, String key) {
        Object cur = tree;
        for (String part : key.split("\\.")) {
            if (!(cur instanceof Map<?, ?> m) || !m.containsKey(part)) {
                return null;
            }
            cur = m.get(part);
        }
        return cur;
    }

    @SuppressWarnings("unchecked")
    private static void put(Map<String, Object> tree, String key, String value) {
        String[] parts = key.split("\\.");
        Map<String, Object> cur = tree;
        for (int i = 0; i < parts.length - 1; i++) {
            Object next = cur.get(parts[i]);
            if (!(next instanceof Map)) {
                next = new LinkedHashMap<String, Object>();
                cur.put(parts[i], next);
            }
            cur = (Map<String, Object>) next;
        }
        cur.put(parts[parts.length - 1], value);
    }
}
