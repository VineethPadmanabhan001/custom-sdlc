package aisdlc.core;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Merged configuration (DD-14): {@code platform.yaml}, then {@code team.yaml}, then {@code .aisdlc/config.yaml}, merged
 * key by key with the later file winning. Maps merge recursively; lists and scalars replace; a key with an empty value
 * is ignored. A built-in defaults file sits below {@code platform.yaml}.
 *
 * <p>Platform-only keys ({@code contract.tests}, {@code network.*}, {@code ui.runtime.*}, {@code guards.form},
 * {@code guards.fixed.*}, {@code models.*}) are read from the platform level only; in the other two files they are dropped and each is
 * reported in {@link #warnings()}.
 *
 * <p>{@code contract.tests} is always one of the strings {@code on}, {@code report}, {@code off}: a YAML boolean
 * (what YAML 1.1 makes of a bare {@code on}) becomes {@code on} or {@code off}.
 */
public final class Config {

    private static final Set<String> PLATFORM_ONLY_KEYS = Set.of("contract.tests", "guards.form");
    private static final Set<String> PLATFORM_ONLY_PARENTS = Set.of("network", "ui.runtime", "guards.fixed", "models");
    private static final String DEFAULTS_RESOURCE = "/aisdlc/core/defaults.yaml";

    private final Map<String, Object> merged;
    private final List<String> warnings;

    private Config(Map<String, Object> merged, List<String> warnings) {
        this.merged = merged;
        this.warnings = warnings;
    }

    /** Loads the three levels for a repo; platform home and team kit come from the environment. */
    public static Config load(Path repoRoot) {
        return load(repoRoot, Locations.fromEnvironment());
    }

    public static Config load(Path repoRoot, Locations locations) {
        Map<String, Object> platform = builtInDefaults();
        Path platformFile = locations.platformFile("platform.yaml");
        if (platformFile != null && Files.isRegularFile(platformFile)) {
            platform = merge(platform, Json.readYamlMap(platformFile));
        }
        Map<String, Object> team = Map.of();
        Path teamFile = locations.teamFile("team.yaml");
        if (teamFile != null && Files.isRegularFile(teamFile)) {
            team = Json.readYamlMap(teamFile);
        }
        Map<String, Object> domain = Map.of();
        Path domainFile = new Paths(repoRoot).repoConfig();
        if (Files.isRegularFile(domainFile)) {
            domain = Json.readYamlMap(domainFile);
        }
        return of(platform, team, domain);
    }

    /** Merges three already-read levels (platform, team, domain). Used by {@code load} and by tests. */
    public static Config of(Map<String, Object> platform, Map<String, Object> team, Map<String, Object> domain) {
        List<String> warnings = new ArrayList<>();
        Map<String, Object> teamClean = deepCopy(team);
        Map<String, Object> domainClean = deepCopy(domain);
        stripPlatformOnly(teamClean, "", "team.yaml", warnings);
        stripPlatformOnly(domainClean, "", Paths.CONFIG_REL, warnings);
        Map<String, Object> result = merge(merge(deepCopy(platform), teamClean), domainClean);
        normalizeContractTests(result);
        return new Config(result, Collections.unmodifiableList(warnings));
    }

    // ---- reading ----

    /** Warnings found while loading, such as a platform-only key set in the team or domain file. */
    public List<String> warnings() {
        return warnings;
    }

    /** The whole merged tree (a copy). */
    public Map<String, Object> toMap() {
        return deepCopy(merged);
    }

    /** The value at a dotted path such as {@code steps.leaseMinutes}, or null when absent. */
    public Object get(String path) {
        Object cur = merged;
        for (String part : path.split("\\.")) {
            if (!(cur instanceof Map<?, ?> m) || !m.containsKey(part)) {
                return null;
            }
            cur = m.get(part);
        }
        return cur;
    }

    public boolean has(String path) {
        return get(path) != null;
    }

    /** The value as text, or null when absent. Booleans and numbers give their text form. */
    public String getString(String path) {
        Object v = get(path);
        return v == null || v instanceof Map || v instanceof List ? null : String.valueOf(v);
    }

    public String getString(String path, String defaultValue) {
        String v = getString(path);
        return v == null ? defaultValue : v;
    }

    /** The value as an integer, or null when absent. A value that is not a whole number gives a usage error. */
    public Integer getInt(String path) {
        Object v = get(path);
        if (v == null) {
            return null;
        }
        if (v instanceof Number n && n.doubleValue() == Math.rint(n.doubleValue())) {
            return n.intValue();
        }
        try {
            return Integer.valueOf(String.valueOf(v).trim());
        } catch (NumberFormatException e) {
            throw AisdlcException.usage("config key '" + path + "' must be a whole number, found: " + v);
        }
    }

    public int getInt(String path, int defaultValue) {
        Integer v = getInt(path);
        return v == null ? defaultValue : v;
    }

    /** The value as a boolean, or null when absent. Accepts true/false, on/off, yes/no. */
    public Boolean getBool(String path) {
        Object v = get(path);
        if (v == null) {
            return null;
        }
        if (v instanceof Boolean b) {
            return b;
        }
        switch (String.valueOf(v).trim().toLowerCase()) {
            case "true", "on", "yes":
                return Boolean.TRUE;
            case "false", "off", "no":
                return Boolean.FALSE;
            default:
                throw AisdlcException.usage("config key '" + path + "' must be true or false, found: " + v);
        }
    }

    public boolean getBool(String path, boolean defaultValue) {
        Boolean v = getBool(path);
        return v == null ? defaultValue : v;
    }

    /** The list at the path; empty when absent. A scalar gives a one-element list. */
    public List<Object> getList(String path) {
        Object v = get(path);
        if (v == null) {
            return List.of();
        }
        if (v instanceof List<?> l) {
            return new ArrayList<>(l);
        }
        if (v instanceof Map) {
            throw AisdlcException.usage("config key '" + path + "' must be a list, found a map");
        }
        return List.of(v);
    }

    public List<String> getStringList(String path) {
        List<String> out = new ArrayList<>();
        for (Object o : getList(path)) {
            out.add(String.valueOf(o));
        }
        return out;
    }

    /** The map at the path (a copy, in file order); empty when absent. */
    @SuppressWarnings("unchecked")
    public Map<String, Object> getMap(String path) {
        Object v = get(path);
        if (v == null) {
            return new LinkedHashMap<>();
        }
        if (!(v instanceof Map)) {
            throw AisdlcException.usage("config key '" + path + "' must be a map, found: " + v);
        }
        return deepCopy((Map<String, Object>) v);
    }

    // ---- merging ----

    /** Deep merge: maps merge key by key, everything else in {@code overlay} replaces; null values are skipped. */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> merge(Map<String, Object> base, Map<String, Object> overlay) {
        Map<String, Object> out = deepCopy(base);
        for (Map.Entry<String, Object> e : overlay.entrySet()) {
            Object value = e.getValue();
            if (value == null) {
                continue;
            }
            Object existing = out.get(e.getKey());
            if (value instanceof Map && existing instanceof Map) {
                out.put(e.getKey(), merge((Map<String, Object>) existing, (Map<String, Object>) value));
            } else {
                out.put(e.getKey(), deepCopyValue(value));
            }
        }
        return out;
    }

    private static void stripPlatformOnly(Map<String, Object> layer, String prefix, String label, List<String> warnings) {
        for (String key : new ArrayList<>(layer.keySet())) {
            String path = prefix.isEmpty() ? key : prefix + "." + key;
            Object value = layer.get(key);
            if (PLATFORM_ONLY_KEYS.contains(path)) {
                layer.remove(key);
                warnings.add(warning(label, path));
            } else if (PLATFORM_ONLY_PARENTS.contains(path)) {
                layer.remove(key);
                if (value instanceof Map<?, ?> children) {
                    for (Object child : children.keySet()) {
                        warnings.add(warning(label, path + "." + child));
                    }
                } else if (value != null) {
                    warnings.add(warning(label, path));
                }
            } else if (value instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> child = (Map<String, Object>) value;
                stripPlatformOnly(child, path, label, warnings);
            }
        }
    }

    private static String warning(String label, String key) {
        return label + ": '" + key + "' can only be set in platform.yaml; ignored";
    }

    @SuppressWarnings("unchecked")
    private static void normalizeContractTests(Map<String, Object> tree) {
        Object contract = tree.get("contract");
        if (contract instanceof Map<?, ?> c) {
            Map<String, Object> cm = (Map<String, Object>) c;
            Object v = cm.get("tests");
            if (v instanceof Boolean b) {
                cm.put("tests", b ? "on" : "off");
            } else if (v != null) {
                cm.put("tests", String.valueOf(v).trim().toLowerCase());
            }
        }
    }

    private static Map<String, Object> builtInDefaults() {
        try (InputStream in = Config.class.getResourceAsStream(DEFAULTS_RESOURCE)) {
            if (in == null) {
                throw AisdlcException.internal("built-in defaults are missing from the jar");
            }
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            Object v = Json.yamlMapper().readValue(text, Object.class);
            @SuppressWarnings("unchecked")
            Map<String, Object> m = (Map<String, Object>) v;
            return m;
        } catch (IOException e) {
            throw AisdlcException.internal("cannot read the built-in defaults: " + e.getMessage(), e);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> deepCopy(Map<String, Object> m) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : m.entrySet()) {
            out.put(e.getKey(), deepCopyValue(e.getValue()));
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Object deepCopyValue(Object v) {
        if (v instanceof Map) {
            return deepCopy((Map<String, Object>) v);
        }
        if (v instanceof List<?> l) {
            List<Object> out = new ArrayList<>();
            for (Object o : l) {
                out.add(deepCopyValue(o));
            }
            return out;
        }
        return v;
    }
}
