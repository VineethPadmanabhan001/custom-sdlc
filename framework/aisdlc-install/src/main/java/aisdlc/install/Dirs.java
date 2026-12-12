package aisdlc.install;

import aisdlc.core.AisdlcException;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;

/** Folder helpers. */
final class Dirs {

    private Dirs() {
    }

    /** Deletes a folder and everything in it. Read-only files (git's object files) are made writable first. */
    static void deleteRecursively(Path dir) {
        if (!Files.exists(dir)) {
            return;
        }
        try {
            Files.walkFileTree(dir, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    delete(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path d, IOException exc) throws IOException {
                    delete(d);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            throw AisdlcException.refused("cannot delete " + dir + ": " + e.getMessage()
                    + " (is a program using a file in it?)");
        }
    }

    private static void delete(Path p) throws IOException {
        try {
            Files.delete(p);
        } catch (IOException first) {
            p.toFile().setWritable(true);
            Files.delete(p);
        }
    }
}
