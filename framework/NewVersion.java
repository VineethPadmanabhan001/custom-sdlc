import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Raises the version of aisdlc everywhere it stands: each {@code pom.xml}, {@code platform/compatibility.yaml} and
 * {@code platform/plugin/plugin.json}. Run it in the folder {@code framework}; it needs no build and no network:
 *
 * <pre>java NewVersion.java 0.2.0</pre>
 *
 * The poms get {@code 0.2.0-SNAPSHOT}, the two platform files {@code 0.2.0}. Each change is printed. Then build with
 * {@code mvn -B clean install}: {@code clean} matters, since files of the old version beside the new ones fail the build.
 */
public class NewVersion {

    private static final Pattern PROJECT = Pattern.compile("<groupId>aisdlc</groupId>\\s*<artifactId>aisdlc-parent</artifactId>\\s*"
            + "<version>([^<]+)</version>");

    public static void main(String[] args) throws IOException {
        if (args.length != 1 || !args[0].matches("\\d+\\.\\d+\\.\\d+")) {
            System.err.println("usage, in the folder framework: java NewVersion.java 0.2.0");
            System.exit(2);
        }
        Path parent = Path.of("pom.xml");
        Matcher m = Files.isRegularFile(parent) ? PROJECT.matcher(read(parent)) : null;
        if (m == null || !m.find()) {
            System.err.println("this is not the folder framework of aisdlc: no pom.xml of aisdlc-parent here");
            System.exit(2);
        }
        String old = m.group(1);
        String next = args[0] + "-SNAPSHOT";
        List<Path> poms = new ArrayList<>(List.of(parent));
        try (Stream<Path> s = Files.list(Path.of(""))) {
            s.map(d -> d.resolve("pom.xml")).filter(Files::isRegularFile).sorted().forEach(poms::add);
        }
        for (Path p : poms) {
            change(p, PROJECT, next);
        }
        change(Path.of("platform", "compatibility.yaml"), Pattern.compile("(?m)^release: *(\\S+)"), args[0]);
        change(Path.of("platform", "plugin", "plugin.json"), Pattern.compile("\"version\": *\"([^\"]+)\""), args[0]);
        System.out.println("from " + old + " to " + next + ". Now: mvn -B clean install");
    }

    private static String read(Path p) throws IOException {
        return Files.readString(p, StandardCharsets.UTF_8);
    }

    /** Puts {@code version} in the place of the pattern's group, where it stands first; stops when it stands nowhere. */
    private static void change(Path p, Pattern where, String version) throws IOException {
        String s = read(p);
        Matcher m = where.matcher(s);
        if (!m.find()) {
            System.err.println("no version found in " + p);
            System.exit(1);
        }
        Files.writeString(p, s.substring(0, m.start(1)) + version + s.substring(m.end(1)), StandardCharsets.UTF_8);
        System.out.println(p + ": " + m.group(1) + " -> " + version);
    }
}
