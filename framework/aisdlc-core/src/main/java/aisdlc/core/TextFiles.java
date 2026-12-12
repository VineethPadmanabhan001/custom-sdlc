package aisdlc.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

/** Reading and writing text files the way every generated file must be: UTF-8, no BOM, LF line endings. */
public final class TextFiles {

    private TextFiles() {
    }

    /** Reads a UTF-8 file; a leading BOM is dropped. */
    public static String read(Path file) {
        try {
            String s = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
            return s.startsWith("﻿") ? s.substring(1) : s;
        } catch (IOException e) {
            throw AisdlcException.internal("cannot read " + file + ": " + e.getMessage(), e);
        }
    }

    /** Converts CRLF and lone CR to LF. */
    public static String normalizeNewlines(String text) {
        return text.replace("\r\n", "\n").replace('\r', '\n');
    }

    /** Writes the text (newlines normalised to LF), creating parent folders. Not atomic. */
    public static void write(Path file, String text) {
        try {
            createParents(file);
            Files.write(file, normalizeNewlines(text).getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw AisdlcException.internal("cannot write " + file + ": " + e.getMessage(), e);
        }
    }

    /** Writes to a temp file next to the target, then renames it over the target. */
    public static void writeAtomic(Path file, String text) {
        try {
            createParents(file);
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp-" + Ids.randomHex(4));
            Files.write(tmp, normalizeNewlines(text).getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
            try {
                moveOver(tmp, file);
            } catch (IOException | RuntimeException e) {
                Files.deleteIfExists(tmp);
                throw e;
            }
        } catch (IOException e) {
            throw AisdlcException.internal("cannot write " + file + ": " + e.getMessage(), e);
        }
    }

    private static void moveOver(Path tmp, Path target) throws IOException {
        IOException last = null;
        for (int attempt = 0; attempt < 10; attempt++) {
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                return;
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
                return;
            } catch (IOException e) {
                // On Windows a reader that has the target open makes the rename fail for a moment.
                last = e;
                try {
                    Thread.sleep(20L * (attempt + 1));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        throw last;
    }

    private static void createParents(Path file) throws IOException {
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
    }
}
