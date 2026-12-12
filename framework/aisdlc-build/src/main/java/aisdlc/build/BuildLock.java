package aisdlc.build;

import aisdlc.core.AisdlcException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;

/**
 * The build lock {@code .aisdlc/local/build.lock} (spec section 9.1): one Maven run at a time. The file is created with
 * CREATE_NEW and holds the PID of the process that took it; it is stale when that process is gone. A second run is
 * refused with exit 3. This lock is separate from the state lock, which is never held during a long process.
 */
public final class BuildLock implements AutoCloseable {

    /** A lock file with no readable PID is taken over only when it is older than this (its creator may still be writing). */
    private static final Duration UNREADABLE_GRACE = Duration.ofSeconds(10);

    private final Path file;
    private final String owner;
    private boolean closed;

    private BuildLock(Path file, String owner) {
        this.file = file;
        this.owner = owner;
    }

    /** Takes the lock; exit 3 when a live process holds it. A stale lock (its process is gone) is taken over. */
    public static BuildLock acquire(Path file) {
        long me = ProcessHandle.current().pid();
        String owner = me + "\n";
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
        } catch (IOException e) {
            throw AisdlcException.refused("cannot prepare the build lock " + file + ": " + e.getMessage());
        }
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                Files.writeString(file, owner, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                return new BuildLock(file, owner);
            } catch (FileAlreadyExistsException e) {
                long holder = holder(file);
                if (holder > 0 && alive(holder)) {
                    throw AisdlcException.refused("another build is running (process " + holder + " holds "
                            + file.getFileName() + "); wait for it to finish");
                }
                if (holder <= 0 && !oldEnough(file)) {
                    throw AisdlcException.refused("another build has just started (" + file.getFileName() + "); try again in a moment");
                }
                try {
                    Files.deleteIfExists(file);
                } catch (IOException ex) {
                    throw AisdlcException.refused("cannot remove the stale build lock " + file + ": " + ex.getMessage());
                }
            } catch (IOException e) {
                throw AisdlcException.refused("cannot take the build lock " + file + ": " + e.getMessage());
            }
        }
        throw AisdlcException.refused("cannot take the build lock " + file + ": another build keeps taking it");
    }

    /** The PID the lock file holds, or -1 when the file is missing or unreadable. */
    public static long holder(Path file) {
        try {
            return Long.parseLong(Files.readString(file, StandardCharsets.UTF_8).trim());
        } catch (IOException | NumberFormatException e) {
            return -1;
        }
    }

    /** True when a live process holds the lock file at {@code file}. */
    public static boolean held(Path file) {
        if (!Files.exists(file)) {
            return false;
        }
        long h = holder(file);
        return h > 0 ? alive(h) : !oldEnough(file);
    }

    private static boolean alive(long pid) {
        return ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false);
    }

    private static boolean oldEnough(Path file) {
        try {
            return Files.getLastModifiedTime(file).toInstant().isBefore(Instant.now().minus(UNREADABLE_GRACE));
        } catch (IOException e) {
            return true;
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            if (Files.exists(file) && owner.equals(Files.readString(file, StandardCharsets.UTF_8))) {
                Files.deleteIfExists(file);
            }
        } catch (IOException e) {
            // a lock left behind goes stale when this process ends
        }
    }
}
