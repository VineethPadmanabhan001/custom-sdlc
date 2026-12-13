package aisdlc.install;

import java.io.IOException;
import java.nio.file.Path;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

/** The version a jar's manifest names ({@code Implementation-Version}); the UI jar and the tool jar carry it (1c 14.1). */
final class JarVersion {

    private JarVersion() {
    }

    /** The version, or null when the file is not a jar, or its manifest names none. */
    static String of(Path jar) {
        try (JarFile jf = new JarFile(jar.toFile())) {
            Manifest m = jf.getManifest();
            String v = m == null ? null : m.getMainAttributes().getValue("Implementation-Version");
            return v == null || v.isBlank() ? null : v.strip();
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }
}
