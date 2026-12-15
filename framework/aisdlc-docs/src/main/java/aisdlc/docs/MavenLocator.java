package aisdlc.docs;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds the Maven command of the repo and the places the local Maven repository may be. */
final class MavenLocator {

    private static final Pattern LOCAL_REPOSITORY = Pattern.compile("<localRepository>\\s*([^<]+?)\\s*</localRepository>");
    private static final Pattern REPO_LOCAL_OPTION = Pattern.compile("-Dmaven\\.repo\\.local=(\\S+)");

    private MavenLocator() {
    }

    /** The repo's Maven wrapper (absolute path), else {@code mvn} from the path; on Windows a program is found by its full name only. */
    static String mvnw(Path repoRoot) {
        boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
        Path wrapper = repoRoot.resolve(windows ? "mvnw.cmd" : "mvnw");
        return Files.isRegularFile(wrapper) ? wrapper.toAbsolutePath().toString() : windows ? "mvn.cmd" : "mvn";
    }

    /** {@code .mvn/maven.config}, then {@code ~/.m2/settings.xml}, then {@code ~/.m2/repository}. */
    static List<Path> localRepositories(Path repoRoot) {
        List<Path> out = new ArrayList<>();
        Path config = repoRoot.resolve(".mvn").resolve("maven.config");
        String fromConfig = firstMatch(config, REPO_LOCAL_OPTION);
        if (fromConfig != null) {
            out.add(resolve(repoRoot, fromConfig));
        }
        String home = System.getProperty("user.home");
        if (home != null) {
            Path m2 = Path.of(home).resolve(".m2");
            String fromSettings = firstMatch(m2.resolve("settings.xml"), LOCAL_REPOSITORY);
            if (fromSettings != null) {
                out.add(resolve(repoRoot, fromSettings.replace("${user.home}", home)));
            }
            out.add(m2.resolve("repository"));
        }
        return out;
    }

    private static Path resolve(Path base, String text) {
        String t = text.replace("\"", "");
        return base.resolve(t).normalize();
    }

    private static String firstMatch(Path file, Pattern pattern) {
        if (!Files.isRegularFile(file)) {
            return null;
        }
        try {
            Matcher m = pattern.matcher(Files.readString(file, StandardCharsets.UTF_8));
            return m.find() ? m.group(1) : null;
        } catch (IOException e) {
            return null;
        }
    }
}
