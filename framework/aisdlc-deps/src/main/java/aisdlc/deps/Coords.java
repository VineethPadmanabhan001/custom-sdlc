package aisdlc.deps;

/** Maven coordinates: group, artifact and version. The version may still be a property ({@code ${x}}) until resolved. */
public record Coords(String groupId, String artifactId, String version) {

    /** {@code g:a}. */
    public String key() {
        return groupId + ":" + artifactId;
    }

    /** True for a {@code -SNAPSHOT} version, which Maven may replace at any time. */
    public boolean snapshot() {
        return version != null && version.endsWith("-SNAPSHOT");
    }

    /**
     * True when every part is plain (letters, digits, {@code . _ -}, and {@code +} in the version): safe as a folder name
     * and as a Maven argument. A version that is still a property is not.
     */
    public boolean plain() {
        return groupId != null && artifactId != null && version != null && Maven.PART.matcher(groupId).matches()
                && Maven.PART.matcher(artifactId).matches() && Maven.VERSION.matcher(version).matches();
    }

    /** True when the group starts with one of the prefixes; a prefix ending in a dot also matches the group without it. */
    public static boolean internal(String groupId, java.util.List<String> prefixes) {
        if (groupId == null) {
            return false;
        }
        for (String p : prefixes) {
            if (p == null || p.isBlank()) {
                continue;
            }
            String prefix = p.strip();
            if (groupId.startsWith(prefix) || (prefix.endsWith(".") && groupId.equals(prefix.substring(0, prefix.length() - 1)))) {
                return true;
            }
        }
        return false;
    }

    @Override
    public String toString() {
        return groupId + ":" + artifactId + ":" + version;
    }
}
