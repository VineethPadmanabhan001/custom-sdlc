package aisdlc.engine;

import java.util.ArrayList;
import java.util.List;

/**
 * The task-tests check (WP41, the 1b eval's finding): a task is not done until the tests it names have run. After a green
 * precheck in a task attempt, every entry of the task's {@code Tests} must match a passed test of that precheck
 * ({@code tests.passed}, IDs {@code classname#name}, section 9.4). An entry with no match makes the attempt red, kind
 * {@value #KIND}.
 *
 * <p><b>Matching.</b>
 * <ul>
 *   <li>An entry {@code Class} matches a passed ID whose class part is {@code Class}, ends with {@code .Class}, or is a
 *       nested class of one of those ({@code Class$Inner}, at any depth). An entry may carry a package
 *       ({@code com.example.Class}) or a nested name ({@code Class$Inner}).</li>
 *   <li>An entry {@code Class#method} matches the same class (by the rule above) with that method name, allowing the
 *       suffixes Surefire puts after it: {@code ()}, {@code (...)} and {@code [n]}, as in {@code method(String)[2]}. A
 *       trailing {@code ()} on the entry is ignored.</li>
 *   <li>Names are compared as they are written (Java names are case-sensitive). No wildcards.</li>
 * </ul>
 */
public final class TaskTests {

    /** The kind of a red attempt whose named tests did not run (in its summary and in {@code attempt.failed}). */
    public static final String KIND = "task-tests";

    private TaskTests() {
    }

    /**
     * The entries of {@code named} that no passed test matches, in their order.
     *
     * @param named  the task's {@code Tests} entries ({@code none} already gives an empty list)
     * @param passed the passed test IDs, or null when the runner does not report them (nothing is then missing)
     */
    public static List<String> missing(List<String> named, List<String> passed) {
        List<String> out = new ArrayList<>();
        if (named == null || passed == null) {
            return out;
        }
        for (String entry : named) {
            if (entry == null || entry.isBlank()) {
                continue;
            }
            boolean found = false;
            for (String id : passed) {
                if (id != null && matches(entry, id)) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                out.add(entry.strip());
            }
        }
        return out;
    }

    /** True when the plan's entry ({@code Class} or {@code Class#method}) names the passed test {@code passedId}. */
    public static boolean matches(String entry, String passedId) {
        String e = entry.strip();
        int hash = e.indexOf('#');
        String entryClass = hash < 0 ? e : e.substring(0, hash).strip();
        String entryMethod = hash < 0 ? null : e.substring(hash + 1).strip();
        if (entryClass.isEmpty() || (entryMethod != null && entryMethod.isEmpty())) {
            return false;
        }
        if (entryMethod != null && entryMethod.endsWith("()")) {
            entryMethod = entryMethod.substring(0, entryMethod.length() - 2);
            if (entryMethod.isEmpty()) {
                return false;
            }
        }
        String id = passedId.strip();
        int idHash = id.indexOf('#');
        if (idHash <= 0) {
            return false; // no class part
        }
        String idClass = id.substring(0, idHash);
        String idName = id.substring(idHash + 1);
        if (!classMatches(entryClass, idClass)) {
            return false;
        }
        return entryMethod == null || methodMatches(entryMethod, idName);
    }

    /** The class part is the entry, ends with {@code .entry}, or is a nested class of either. */
    static boolean classMatches(String entryClass, String idClass) {
        if (sameClass(entryClass, idClass)) {
            return true;
        }
        for (int i = idClass.indexOf('$'); i > 0; i = idClass.indexOf('$', i + 1)) {
            if (sameClass(entryClass, idClass.substring(0, i))) {
                return true;
            }
        }
        return false;
    }

    private static boolean sameClass(String entryClass, String candidate) {
        return candidate.equals(entryClass) || candidate.endsWith("." + entryClass);
    }

    /** The name is the method, or the method followed by Surefire's {@code (...)} or {@code [n]}. */
    static boolean methodMatches(String method, String name) {
        if (name.equals(method)) {
            return true;
        }
        if (!name.startsWith(method)) {
            return false;
        }
        char next = name.charAt(method.length());
        return next == '(' || next == '[';
    }
}
