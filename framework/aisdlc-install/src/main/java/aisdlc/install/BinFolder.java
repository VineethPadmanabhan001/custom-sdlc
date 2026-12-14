package aisdlc.install;

import aisdlc.core.AisdlcException;
import aisdlc.core.UserHome;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** {@code <user home>\bin}: the stable jar copies and the two command files (spec 15.1 step 2, O-11). */
final class BinFolder {

    private final UserHome home;

    BinFolder(UserHome home) {
        this.home = home;
    }

    /**
     * Copies the jars to their stable paths and writes the command files for this version. {@code teamDir} may be null
     * (no team kit).
     */
    void activate(VersionSource source, Path teamDir) {
        // the UI's folders (14.3): runtime\ is what aisdlc-ui.cmd passes as loader.path (empty unless ui.runtime.source is
        // mirror), ui\ holds instance.json, the launch files and the log. Nothing else user-wide changes (DD-23).
        for (Path dir : new Path[] {home.binDir(), home.runtimeDir(), home.uiDir()}) {
            try {
                Files.createDirectories(dir);
            } catch (IOException e) {
                throw AisdlcException.internal("cannot create " + dir + ": " + e.getMessage(), e);
            }
        }
        removeLeftovers();
        // the jars first, the command files last: a failure before the command files leaves commands that still start the
        // old version's own jar, which is untouched (review M4)
        replace(source.jar(), home.stableJar());
        if (source.uiJar() != null) {
            replace(source.uiJar(), home.binDir().resolve("aisdlc-ui.jar"));
        }
        // the PowerShell guard's stable copy, which a repo's hook names when the stable jar installed it: it moves with
        // the jar, so an update takes effect at once and not at each repo's next guard install (review, FP1)
        Path guardScript = source.platformHome() == null ? null : source.platformHome().resolve("guards/guard.ps1");
        if (guardScript != null && Files.isRegularFile(guardScript)) {
            replace(guardScript, home.binDir().resolve(aisdlc.guard.GuardInstaller.STABLE_SCRIPT));
        }
        CmdFiles.write(home.binDir().resolve(CmdFiles.AISDLC_CMD), CmdFiles.aisdlcCmd(source.platformHome(), teamDir, source.jar()));
        CmdFiles.write(home.binDir().resolve(CmdFiles.UI_CMD), CmdFiles.uiCmd(source.platformHome(), teamDir));
    }

    /**
     * Copies over an existing file. A jar that a running program holds cannot be overwritten on Windows, but it can
     * often be renamed; the renamed copy is deleted at the next setup or update.
     */
    static void replace(Path from, Path to) {
        try {
            if (Files.exists(to) && sameFile(from, to)) {
                return;
            }
            try {
                Files.copy(from, to, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException first) {
                Path aside = to.resolveSibling(to.getFileName() + ".old-" + System.nanoTime());
                try {
                    Files.move(to, aside);
                    Files.copy(from, to);
                } catch (IOException second) {
                    throw AisdlcException.refused("cannot replace " + to + ": " + first.getMessage()
                            + ". A program is using it. Close it, or run the command from the version's own jar: java -jar \""
                            + from + "\" ...");
                }
            }
        } catch (IOException e) {
            throw AisdlcException.internal("cannot copy " + from + " to " + to + ": " + e.getMessage(), e);
        }
    }

    private static boolean sameFile(Path a, Path b) throws IOException {
        return Files.isSameFile(a, b);
    }

    private void removeLeftovers() {
        try (DirectoryStream<Path> s = Files.newDirectoryStream(home.binDir(), "*.old-*")) {
            for (Path p : s) {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    // still in use: leave it for the next time
                }
            }
        } catch (IOException e) {
            // nothing to clean
        }
    }
}
