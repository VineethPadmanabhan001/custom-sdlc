package aisdlc.install;

import aisdlc.core.InstallInfo;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.NodeList;

/**
 * Doctor's folder lines (D-090): where aisdlc and the build keep their files on this machine, how much room the drive of
 * each has left, and how to move the folder. A drive with less than {@link #LOW_BYTES} left gives a warning, never a
 * failure: a full drive stops a build with "There is not enough space on the disk", and the line says what to do before
 * that happens.
 *
 * <ul>
 *   <li>{@code folder-home}: the user home, with the jars, the plugins, the knowledge sources and the cache of library
 *       sources; moved with {@code setup --user-home}.</li>
 *   <li>{@code folder-clones}: where clones of other repos go; set with {@code setup --clone-dir}.</li>
 *   <li>{@code folder-maven}: Maven's local repository, usually the largest; Maven's own {@code settings.xml} moves it.</li>
 *   <li>{@code folder-temp}: the temporary files of a build; {@code TEMP} and {@code TMP} move them.</li>
 * </ul>
 */
final class FolderChecks {

    /** Less than this left on a folder's drive is a warning: 1 GB. A build needs a few hundred MB. */
    static final long LOW_BYTES = 1L << 30;

    private final InstallEnvironment env;
    private final InstallInfo record;

    FolderChecks(InstallEnvironment env, InstallInfo record) {
        this.env = env;
        this.record = record;
    }

    List<DoctorCheck> run() {
        List<DoctorCheck> out = new ArrayList<>();
        String team = record != null && record.team != null && record.team.name != null ? record.team.name : "<name>";
        out.add(line("folder-home", "The aisdlc folder (jars, plugins, knowledge, cache of library sources)",
                env.userHome().root(), "move it with: aisdlc setup --team " + team + " --user-home <folder on another drive>"));
        out.add(clones(team));
        Path settings = env.userProfile().resolve(".m2").resolve("settings.xml");
        out.add(line("folder-maven", "Maven's local repository", mavenRepository(settings, env.userProfile()),
                "move it with <localRepository> in " + settings + " (Maven's own setting)"));
        out.add(line("folder-temp", "Temporary files of a build", tempDir(),
                "set TEMP and TMP to a folder on another drive in the terminal you build from"));
        return out;
    }

    private DoctorCheck clones(String team) {
        String title = "Clones of other repos";
        String how = "aisdlc setup --team " + team + " --clone-dir <folder>";
        if (record == null || record.cloneDir == null || record.cloneDir.isBlank()) {
            return DoctorCheck.info("folder-clones", title, "beside each repo, on the repo's drive (another folder: " + how + ")");
        }
        Path dir = record.cloneDirPath();
        if (dir == null) {
            return DoctorCheck.warn("folder-clones", title, "install.json names '" + record.cloneDir + "', which is not a "
                    + "full path, so clones go beside each repo. Set it again: " + how);
        }
        return line("folder-clones", title, dir, "choose another with: " + how);
    }

    /** One folder: OK with the room left, or a warning that says how to move it. Without a figure: the folder alone. */
    private DoctorCheck line(String id, String title, Path folder, String how) {
        long free = env.space().usable(folder);
        if (free < 0) {
            return DoctorCheck.info(id, title, folder.toString());
        }
        String room = gb(free) + " GB free on " + drive(folder);
        return free < LOW_BYTES ? DoctorCheck.warn(id, title, folder + " (" + room + "): little room left; " + how)
                : DoctorCheck.ok(id, title, folder + " (" + room + ")");
    }

    private static String gb(long bytes) {
        return String.format(Locale.ROOT, "%.1f", bytes / (double) (1L << 30));
    }

    private static String drive(Path folder) {
        Path root = folder.toAbsolutePath().getRoot();
        return root == null ? "its drive" : root.toString();
    }

    /** {@code TEMP}, then {@code TMP}, then the folder this Java uses. */
    private Path tempDir() {
        for (String name : List.of("TEMP", "TMP")) {
            String v = env.env().apply(name);
            if (v != null && !v.isBlank()) {
                try {
                    return Path.of(v.strip()).toAbsolutePath().normalize();
                } catch (InvalidPathException e) {
                    // not a folder name: try the next
                }
            }
        }
        return Path.of(System.getProperty("java.io.tmpdir", ".")).toAbsolutePath().normalize();
    }

    /** {@code <localRepository>} of the user's {@code settings.xml}, else {@code <profile>\.m2\repository}. */
    static Path mavenRepository(Path settings, Path profile) {
        Path standard = profile.resolve(".m2").resolve("repository");
        if (!Files.isRegularFile(settings)) {
            return standard;
        }
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setExpandEntityReferences(false);
            NodeList nodes = f.newDocumentBuilder().parse(settings.toFile()).getElementsByTagName("localRepository");
            if (nodes.getLength() == 0) {
                return standard;
            }
            String text = nodes.item(0).getTextContent();
            if (text == null || text.isBlank()) {
                return standard;
            }
            Path named = Path.of(text.strip().replace("${user.home}", profile.toString()));
            return named.isAbsolute() ? named.normalize() : standard;
        } catch (Exception e) {
            return standard; // a settings.xml that cannot be read: the mirror check already says so
        }
    }
}
