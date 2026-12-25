package aisdlc.install;

import aisdlc.core.AisdlcException;
import aisdlc.core.InstallInfo;
import aisdlc.core.Locations;
import aisdlc.core.UserHome;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * One version of the three artefacts, laid out as a platform home: the platform zip unpacked, with
 * {@code bin\aisdlc.jar} (and {@code bin\aisdlc-ui.jar}) beside it (spec 15.5: an unpacked platform zip plus
 * {@code bin\aisdlc.jar} is a platform home).
 *
 * @param version      the version text, also the folder name
 * @param platformHome the platform home of this version
 * @param jar          the tool jar to copy to the stable path
 * @param uiJar        the UI jar, or null when there is none
 * @param source       {@code image}, {@code from} or {@code maven} ({@link InstallInfo})
 */
public record VersionSource(String version, Path platformHome, Path jar, Path uiJar, String source) {

    private static final Pattern PLATFORM_ZIP = Pattern.compile("aisdlc-platform-(.+)\\.zip");
    private static final Pattern SAFE_VERSION = Pattern.compile("[0-9A-Za-z][0-9A-Za-z._+-]*");

    /**
     * The version the running jar belongs to, on the image ({@code C:\ProgramData\aisdlc\<v>\}): the platform home that
     * {@code AISDLC_HOME} or the jar's own place names. It must hold {@code platform.yaml}.
     */
    public static VersionSource fromImage(Locations locations) {
        Path home = locations.platformHome();
        if (home == null || !Files.isRegularFile(home.resolve("platform.yaml"))) {
            throw AisdlcException.usage("no platform home found for the running jar"
                    + (home == null ? "" : " (" + home + " has no platform.yaml)")
                    + ". On the image the jar sits in <platform home>\\bin; elsewhere give --from <dir> with the three artefacts.");
        }
        Path jar = home.resolve("bin").resolve("aisdlc.jar");
        if (!Files.isRegularFile(jar)) {
            Path running = runningJar();
            if (running == null) {
                throw AisdlcException.usage("the platform home " + home + " has no bin\\aisdlc.jar, and the running code is not a jar."
                        + " Give --from <dir> with the three artefacts.");
            }
            jar = running;
        }
        Path ui = home.resolve("bin").resolve("aisdlc-ui.jar");
        String name = home.getFileName() == null ? "image" : home.getFileName().toString();
        return new VersionSource(name, home, jar, Files.isRegularFile(ui) ? ui : null, InstallInfo.SOURCE_IMAGE);
    }

    /**
     * This version, copied whole into {@code <user home>\<version>\}: for a user home the developer moved (D-090), whose
     * installed version would otherwise stay in the earlier folder with the command files pointing at it. An older copy
     * there is replaced. The version that runs this command is the one copied from, so nothing in use is written.
     */
    VersionSource copiedInto(UserHome home) {
        Path target = home.root().resolve(version);
        if (target.equals(platformHome)) {
            return this;
        }
        Dirs.deleteRecursively(target);
        try (Stream<Path> files = Files.walk(platformHome)) {
            for (Path from : (Iterable<Path>) files::iterator) {
                Path to = target.resolve(platformHome.relativize(from).toString());
                if (Files.isDirectory(from)) {
                    Files.createDirectories(to);
                } else {
                    Files.createDirectories(to.getParent());
                    Files.copy(from, to, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        } catch (IOException e) {
            throw AisdlcException.refused("cannot copy version " + version + " from " + platformHome + " to " + target + ": "
                    + e.getMessage() + ". Give --from <dir> with the three artefacts instead.");
        }
        Path newJar = target.resolve("bin").resolve("aisdlc.jar");
        if (!Files.isRegularFile(newJar)) {
            // the earlier platform home had no jar of its own (the running jar stood in): keep naming that one
            return new VersionSource(version, target, jar, uiJar, source);
        }
        Path newUi = target.resolve("bin").resolve("aisdlc-ui.jar");
        return new VersionSource(version, target, newJar, Files.isRegularFile(newUi) ? newUi : null, source);
    }

    /**
     * Unpacks the artefacts of {@code dir} ({@code aisdlc-platform-<v>.zip}, {@code aisdlc-<v>.jar},
     * {@code aisdlc-ui-<v>.jar}) into {@code <user home>\<v>\}. An older unpack of the same version is replaced.
     */
    public static VersionSource unpack(Path dir, UserHome home, String source) {
        return unpack(dir, home, source, false);
    }

    /**
     * As above. With {@code requireUi}, a folder without {@code aisdlc-ui-<v>.jar} is refused before anything changes: an
     * update would otherwise leave the old UI jar in place and report success (review m15).
     */
    public static VersionSource unpack(Path dir, UserHome home, String source, boolean requireUi) {
        return unpack(dir, home, source, requireUi, runningJar());
    }

    /** As above; {@code running} is the jar this code runs from (null: none), which cannot be replaced on Windows. */
    static VersionSource unpack(Path dir, UserHome home, String source, boolean requireUi, Path running) {
        if (!Files.isDirectory(dir)) {
            throw AisdlcException.usage("folder not found: " + dir);
        }
        List<Path> zips = new ArrayList<>();
        try (Stream<Path> s = Files.list(dir)) {
            s.filter(p -> PLATFORM_ZIP.matcher(p.getFileName().toString()).matches()).sorted().forEach(zips::add);
        } catch (IOException e) {
            throw AisdlcException.internal("cannot list " + dir + ": " + e.getMessage(), e);
        }
        if (zips.isEmpty()) {
            throw AisdlcException.usage(dir + " holds no aisdlc-platform-<version>.zip");
        }
        if (zips.size() > 1) {
            throw AisdlcException.usage(dir + " holds more than one platform zip: " + zips.stream()
                    .map(p -> p.getFileName().toString()).toList() + ". Keep one version in the folder.");
        }
        Path zip = zips.get(0);
        Matcher m = PLATFORM_ZIP.matcher(zip.getFileName().toString());
        m.matches();
        String version = m.group(1);
        if (!isSafeVersion(version)) {
            throw AisdlcException.usage("not a usable version in " + zip.getFileName() + ": " + version);
        }
        Path jar = dir.resolve("aisdlc-" + version + ".jar");
        if (!Files.isRegularFile(jar)) {
            throw AisdlcException.usage(dir + " holds no aisdlc-" + version + ".jar");
        }
        Path ui = dir.resolve("aisdlc-ui-" + version + ".jar");
        if (requireUi && !Files.isRegularFile(ui)) {
            throw AisdlcException.usage(dir + " holds no aisdlc-ui-" + version + ".jar. An update replaces the UI jar too:"
                    + " put the UI jar of the same version in the folder.");
        }
        Path target = home.root().resolve(version);
        Path targetJar = target.resolve("bin").resolve("aisdlc.jar");
        // an unpack of the version that is running: its jar is in use and cannot be deleted or replaced (review M4)
        boolean jarInUse = running != null && Files.isRegularFile(targetJar) && sameFile(running, targetJar);
        if (jarInUse) {
            deleteExcept(target, targetJar);
        } else {
            Dirs.deleteRecursively(target);
        }
        unzip(zip, target);
        if (!Files.isRegularFile(target.resolve("platform.yaml"))) {
            throw AisdlcException.usage(zip.getFileName() + " is not a platform zip: it has no platform.yaml at its root");
        }
        try {
            Files.createDirectories(target.resolve("bin"));
            if (jarInUse) {
                if (Files.mismatch(jar, targetJar) != -1) {
                    throw AisdlcException.refused("version " + version + " is the one running this command, and its jar differs from"
                            + " the one in " + dir + ", so it cannot be replaced while it runs. Use a new version number.");
                }
            } else {
                Files.copy(jar, targetJar, StandardCopyOption.REPLACE_EXISTING);
            }
            Path uiTarget = null;
            if (Files.isRegularFile(ui)) {
                uiTarget = target.resolve("bin").resolve("aisdlc-ui.jar");
                Files.copy(ui, uiTarget, StandardCopyOption.REPLACE_EXISTING);
            }
            return new VersionSource(version, target, target.resolve("bin").resolve("aisdlc.jar"), uiTarget, source);
        } catch (IOException e) {
            throw AisdlcException.internal("cannot copy the jars into " + target + ": " + e.getMessage(), e);
        }
    }

    private static boolean sameFile(Path a, Path b) {
        try {
            return Files.isSameFile(a, b);
        } catch (IOException e) {
            return false;
        }
    }

    /** Deletes everything under {@code folder} except the one file {@code keep} (and the folders that hold it). */
    private static void deleteExcept(Path folder, Path keep) {
        Path kept = keep.toAbsolutePath().normalize();
        try (Stream<Path> walk = Files.walk(folder)) {
            for (Path p : (Iterable<Path>) walk.sorted(java.util.Comparator.reverseOrder())::iterator) {
                if (p.equals(folder) || p.toAbsolutePath().normalize().equals(kept) || kept.startsWith(p.toAbsolutePath().normalize())) {
                    continue;
                }
                Files.delete(p);
            }
        } catch (IOException e) {
            throw AisdlcException.refused("cannot clear " + folder + ": " + e.getMessage() + " (is a program using a file in it?)");
        }
    }

    /** Unzips with a check that no entry leaves the target folder. */
    static void unzip(Path zip, Path target) {
        Path root = target.toAbsolutePath().normalize();
        try (ZipFile zf = new ZipFile(zip.toFile())) {
            Files.createDirectories(root);
            var entries = zf.entries();
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                Path out = root.resolve(e.getName()).normalize();
                if (!out.startsWith(root)) {
                    throw AisdlcException.refused("the zip holds an entry outside its folder: " + e.getName());
                }
                if (e.isDirectory()) {
                    Files.createDirectories(out);
                } else {
                    Files.createDirectories(out.getParent());
                    try (InputStream in = zf.getInputStream(e); OutputStream os = Files.newOutputStream(out)) {
                        in.transferTo(os);
                    }
                }
            }
        } catch (IOException e) {
            throw AisdlcException.usage("cannot unpack " + zip + ": " + e.getMessage());
        }
    }

    /** A version is a folder name under the user home and under {@code downloads}: a plain name, no {@code ..} (review A10). */
    public static boolean isSafeVersion(String version) {
        return version != null && SAFE_VERSION.matcher(version).matches() && !version.contains("..");
    }

    /** Refuses a version that is not a plain name; {@code update --version} calls it before any folder is resolved. */
    public static void requireSafeVersion(String version) {
        if (!isSafeVersion(version)) {
            throw AisdlcException.usage("not a usable version: '" + version
                    + "' (letters, digits, . _ + and -, starting with a letter or digit, no ..)");
        }
    }

    /** The jar this code runs from, or null when it runs from a folder (tests, an IDE). */
    static Path runningJar() {
        try {
            var source = VersionSource.class.getProtectionDomain().getCodeSource();
            if (source == null) {
                return null;
            }
            Path p = Path.of(source.getLocation().toURI());
            return Files.isRegularFile(p) ? p : null;
        } catch (URISyntaxException | RuntimeException e) {
            return null;
        }
    }
}
