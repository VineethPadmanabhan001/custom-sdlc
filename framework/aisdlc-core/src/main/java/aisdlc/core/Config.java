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
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Merged configuration (DD-14): {@code platform.yaml}, then {@code team.yaml}, then {@code .aisdlc/config.yaml}, merged
 * key by key with the later file winning. Maps merge recursively; lists and scalars replace; a key with an empty value
 * is ignored. A built-in defaults file sits below {@code platform.yaml}.
 *
 * <p>Platform-only keys ({@code contract.tests}, {@code network.*} except {@code network.docsGroups}, {@code ui.*},
 * {@code guards.form}, {@code guards.fixed.*}, {@code models.*}, {@code build.javaHome}, {@code teams.*}, {@code lint.*})
 * are read from the platform level only; in the other two files they are dropped and each is reported in
 * {@link #warnings()}. Every {@code ui.*} key describes the machine, not how a team works (slice 1c, O-74); 1a and 1b
 * had only {@code ui.runtime.*}. A dropped key is reported by its child under the platform-only parent
 * ({@code ui.port}), or by its grandchild when that child is itself a platform-only parent ({@code ui.runtime.cliPath}).
 *
 * <p>{@code network.docsGroups} (DD-21, O-9) may be set by a team or a repo too: the effective list is {@code core} plus
 * the groups of every level, without repeats. {@code network.docsHosts} stays platform-only.
 *
 * <p><b>The probe layer (O-10).</b> {@code <user home>/platform.local.yaml}, written by {@code doctor --probe}, is merged
 * right above {@code platform.yaml} and still counts as the platform level. Only {@link #PROBE_KEYS} and the keys under
 * {@link #PROBE_PREFIXES} may appear in it; any other key is ignored and reported in {@link #warnings()}.
 *
 * <p>{@code contract.tests} is always one of the strings {@code on}, {@code report}, {@code off}: a YAML boolean
 * (what YAML 1.1 makes of a bare {@code on}) becomes {@code on} or {@code off}.
 */
public final class Config {

    private static final Set<String> PLATFORM_ONLY_KEYS = Set.of("contract.tests", "guards.form", "build.javaHome",
            "deps.api");
    private static final Set<String> PLATFORM_ONLY_PARENTS =
            Set.of("network", "ui", "ui.runtime", "guards.fixed", "models", "teams", "lint");

    /** The single keys the probe layer may set ({@code precheck.inStep}: check 13, A-23). */
    public static final Set<String> PROBE_KEYS = Set.of("guards.form", "network.route", "watch.source", "ui.sdk",
            "precheck.inStep", "deps.api");
    /** The key prefixes the probe layer may set. */
    public static final List<String> PROBE_PREFIXES = List.of("ui.runtime.", "models.tiers.");
    /** The file name of the probe layer, in the user home. */
    public static final String PROBE_FILE = "platform.local.yaml";
    private static final String DOCS_GROUPS = "network.docsGroups";
    private static final String CORE_GROUP = "core";
    private static final String ASK_FIRST = "approvals.askFirst";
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
        List<String> warnings = new ArrayList<>();
        Map<String, Object> platform = builtInDefaults();
        Path platformFile = locations.platformFile("platform.yaml");
        if (platformFile != null && Files.isRegularFile(platformFile)) {
            platform = merge(platform, Json.readYamlMap(platformFile));
        }
        Path probeFile = locations.probeLayerFile();
        if (probeFile != null && Files.isRegularFile(probeFile)) {
            platform = merge(platform, probeLayer(Json.readYamlMap(probeFile), warnings));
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
        return of(platform, team, domain, warnings);
    }

    /** Merges three already-read levels (platform, team, domain). Used by {@code load} and by tests. */
    public static Config of(Map<String, Object> platform, Map<String, Object> team, Map<String, Object> domain) {
        return of(platform, team, domain, new ArrayList<>());
    }

    private static Config of(Map<String, Object> platform, Map<String, Object> team, Map<String, Object> domain,
                             List<String> warnings) {
        Map<String, Object> teamClean = deepCopy(team);
        Map<String, Object> domainClean = deepCopy(domain);
        List<String> groups = new ArrayList<>(List.of(CORE_GROUP));
        addGroups(groups, valueAt(platform, DOCS_GROUPS), "platform.yaml", warnings);
        addGroups(groups, takeDocsGroups(teamClean), "team.yaml", warnings);
        addGroups(groups, takeDocsGroups(domainClean), Paths.CONFIG_REL, warnings);
        stripPlatformOnly(teamClean, "", "team.yaml", warnings);
        stripPlatformOnly(domainClean, "", Paths.CONFIG_REL, warnings);
        stripNotFromRepo(domainClean, warnings);
        List<String> askFirst = new ArrayList<>();
        addNames(askFirst, valueAt(platform, ASK_FIRST));
        addNames(askFirst, onlyStricter(teamClean, "team.yaml", warnings));
        addNames(askFirst, onlyStricter(domainClean, Paths.CONFIG_REL, warnings));
        Map<String, Object> result = merge(merge(deepCopy(platform), teamClean), domainClean);
        normalizeContractTests(result);
        putPath(result, DOCS_GROUPS, new ArrayList<Object>(groups));
        putPath(result, ASK_FIRST, new ArrayList<Object>(askFirst));
        return new Config(result, Collections.unmodifiableList(warnings));
    }

    /** The groups the three levels name plus {@code core}, in that order, without repeats (DD-21). */
    public List<String> docsGroups() {
        return getStringList(DOCS_GROUPS);
    }

    // ---- the approvals (D-082) ----

    /**
     * A team or a repo may only make the approvals stricter: it can let every read ask, and it can add files that always ask.
     * Takes {@code approvals.askFirst} out of the layer and returns it.
     */
    private static Object onlyStricter(Map<String, Object> layer, String label, List<String> warnings) {
        if (!(layer.get("approvals") instanceof Map<?, ?> a)) {
            return null;
        }
        Object reads = a.get("repoReads");
        if (reads != null && !"ask".equals(String.valueOf(reads).strip().toLowerCase(Locale.ROOT))) {
            a.remove("repoReads");
            warnings.add(label + ": 'approvals.repoReads' can only be 'ask' here; the platform decides on 'allow'; ignored");
        }
        return a.remove("askFirst");
    }

    private static void addNames(List<String> out, Object value) {
        for (Object o : value instanceof List<?> l ? l : value == null ? List.of() : List.of(value)) {
            String s = o == null || o instanceof Map || o instanceof List ? "" : String.valueOf(o).strip();
            if (!s.isEmpty() && !out.contains(s)) {
                out.add(s);
            }
        }
    }

    // ---- the probe layer and docsGroups ----

    /** Keeps the probe keys of the layer; reports every other key (O-10). */
    private static Map<String, Object> probeLayer(Map<String, Object> layer, List<String> warnings) {
        Map<String, Object> kept = new LinkedHashMap<>();
        collectProbe(layer, "", kept, warnings);
        return kept;
    }

    @SuppressWarnings("unchecked")
    private static void collectProbe(Map<String, Object> node, String prefix, Map<String, Object> kept, List<String> warnings) {
        for (Map.Entry<String, Object> e : node.entrySet()) {
            String path = prefix.isEmpty() ? e.getKey() : prefix + "." + e.getKey();
            Object v = e.getValue();
            if (isProbeKey(path)) {
                if (v != null) {
                    putPath(kept, path, deepCopyValue(v));
                }
            } else if (v instanceof Map<?, ?> m && !m.isEmpty()) {
                collectProbe((Map<String, Object>) m, path, kept, warnings);
            } else if (v != null) {
                warnings.add(PROBE_FILE + ": '" + path + "' is not a setting the probe may write; ignored");
            }
        }
    }

    private static boolean isProbeKey(String path) {
        if (PROBE_KEYS.contains(path)) {
            return true;
        }
        for (String prefix : PROBE_PREFIXES) {
            if (path.startsWith(prefix) && path.length() > prefix.length()) {
                return true;
            }
        }
        return false;
    }

    /** Removes {@code network.docsGroups} from a team or domain layer and returns its value. */
    private static Object takeDocsGroups(Map<String, Object> layer) {
        Object network = layer.get("network");
        if (network instanceof Map<?, ?> n && n.containsKey("docsGroups")) {
            Object v = n.get("docsGroups");
            n.remove("docsGroups");
            return v;
        }
        return null;
    }

    private static void addGroups(List<String> groups, Object value, String label, List<String> warnings) {
        if (value == null) {
            return;
        }
        List<?> items;
        if (value instanceof List<?> l) {
            items = l;
        } else if (value instanceof String || value instanceof Number || value instanceof Boolean) {
            items = List.of(value);
        } else {
            warnings.add(label + ": 'network.docsGroups' must be a list of group names; ignored");
            return;
        }
        for (Object o : items) {
            if (o == null || o instanceof Map || o instanceof List) {
                warnings.add(label + ": 'network.docsGroups' must hold group names only; ignored");
                continue;
            }
            String g = String.valueOf(o).trim();
            if (!g.isEmpty() && !groups.contains(g)) {
                groups.add(g);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static Object valueAt(Map<String, Object> tree, String path) {
        Object cur = tree;
        for (String part : path.split("\\.")) {
            if (!(cur instanceof Map<?, ?> m) || !m.containsKey(part)) {
                return null;
            }
            cur = ((Map<String, Object>) m).get(part);
        }
        return cur;
    }

    @SuppressWarnings("unchecked")
    private static void putPath(Map<String, Object> tree, String path, Object value) {
        String[] parts = path.split("\\.");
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

    /**
     * Keys a repo may not set (slice 2, section 4): {@code knowledge.*} decides which instructions reach agents, so only the
     * platform and the team kit set it. Dropped from the repo level with a warning.
     */
    private static void stripNotFromRepo(Map<String, Object> domain, List<String> warnings) {
        for (String key : NOT_FROM_REPO) {
            if (domain.containsKey(key)) {
                domain.remove(key);
                warnings.add(Paths.CONFIG_REL + ": '" + key + "' is set by the platform or the team kit only; ignored here");
            }
        }
    }

    /** The top-level keys a repo's own configuration may not set (slice 2). */
    private static final Set<String> NOT_FROM_REPO = Set.of("knowledge");

    private static void stripPlatformOnly(Map<String, Object> layer, String prefix, String label, List<String> warnings) {
        for (String key : new ArrayList<>(layer.keySet())) {
            String path = prefix.isEmpty() ? key : prefix + "." + key;
            Object value = layer.get(key);
            if (PLATFORM_ONLY_KEYS.contains(path)) {
                layer.remove(key);
                warnings.add(warning(label, path));
            } else if (PLATFORM_ONLY_PARENTS.contains(path)) {
                layer.remove(key);
                warnDropped(path, value, label, warnings);
            } else if (value instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> child = (Map<String, Object>) value;
                stripPlatformOnly(child, path, label, warnings);
            }
        }
    }

    /** One warning per child of a dropped platform-only parent; a child that is itself such a parent names its children. */
    private static void warnDropped(String path, Object value, String label, List<String> warnings) {
        if (value instanceof Map<?, ?> children) {
            for (Map.Entry<?, ?> child : children.entrySet()) {
                String childPath = path + "." + child.getKey();
                if (PLATFORM_ONLY_PARENTS.contains(childPath) && child.getValue() instanceof Map<?, ?> m && !m.isEmpty()) {
                    warnDropped(childPath, m, label, warnings);
                } else {
                    warnings.add(warning(label, childPath));
                }
            }
        } else if (value != null) {
            warnings.add(warning(label, path));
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
