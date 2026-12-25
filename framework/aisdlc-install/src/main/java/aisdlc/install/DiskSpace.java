package aisdlc.install;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** How much room is left on the drive of a folder, for doctor's folder lines (D-090). */
@FunctionalInterface
public interface DiskSpace {

    /** Tells nothing: doctor then shows the folders without their free space, and warns about none. */
    DiskSpace UNKNOWN = folder -> -1L;

    /** The bytes a program can still write on the drive of {@code folder}, or -1 when that cannot be told. */
    long usable(Path folder);

    /** The real drives: asks for the nearest folder that exists, since a folder aisdlc has not made yet has no drive to ask. */
    static DiskSpace system() {
        return folder -> {
            Path p = folder == null ? null : folder.toAbsolutePath().normalize();
            while (p != null && !Files.exists(p)) {
                p = p.getParent();
            }
            if (p == null) {
                return -1L;
            }
            try {
                return Files.getFileStore(p).getUsableSpace();
            } catch (IOException | RuntimeException e) {
                return -1L;
            }
        };
    }
}
