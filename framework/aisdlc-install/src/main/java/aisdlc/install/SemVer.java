package aisdlc.install;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A semantic-version tag ({@code v1.2.3}, {@code 1.2.3}, {@code 1.2.3-rc.1}); build metadata is ignored. */
public record SemVer(String tag, int major, int minor, int patch, String pre) implements Comparable<SemVer> {

    private static final Pattern TAG = Pattern.compile("^v?(\\d+)\\.(\\d+)\\.(\\d+)(?:-([0-9A-Za-z.-]+))?(?:\\+[0-9A-Za-z.-]+)?$");

    public static Optional<SemVer> parse(String tag) {
        Matcher m = TAG.matcher(tag.strip());
        if (!m.matches()) {
            return Optional.empty();
        }
        try {
            return Optional.of(new SemVer(tag.strip(), Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)),
                    Integer.parseInt(m.group(3)), m.group(4)));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    public boolean isRelease() {
        return pre == null;
    }

    @Override
    public int compareTo(SemVer o) {
        int c = Integer.compare(major, o.major);
        if (c == 0) {
            c = Integer.compare(minor, o.minor);
        }
        if (c == 0) {
            c = Integer.compare(patch, o.patch);
        }
        if (c != 0) {
            return c;
        }
        if (pre == null || o.pre == null) {
            return pre == null ? (o.pre == null ? 0 : 1) : -1;
        }
        String[] a = pre.split("\\.");
        String[] b = o.pre.split("\\.");
        for (int i = 0; i < Math.min(a.length, b.length); i++) {
            boolean an = a[i].chars().allMatch(Character::isDigit);
            boolean bn = b[i].chars().allMatch(Character::isDigit);
            int r;
            if (an && bn) {
                r = new java.math.BigInteger(a[i]).compareTo(new java.math.BigInteger(b[i]));
            } else if (an != bn) {
                r = an ? -1 : 1;
            } else {
                r = a[i].compareTo(b[i]);
            }
            if (r != 0) {
                return r;
            }
        }
        return Integer.compare(a.length, b.length);
    }

    /** The highest release tag (no pre-release) among the tags, or empty when there is none. */
    public static Optional<SemVer> highestRelease(List<String> tags) {
        List<SemVer> all = new ArrayList<>();
        for (String t : tags) {
            parse(t).filter(SemVer::isRelease).ifPresent(all::add);
        }
        return all.stream().max(Comparator.naturalOrder());
    }
}
