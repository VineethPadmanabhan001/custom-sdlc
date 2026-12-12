package aisdlc.core;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Collection;
import java.util.HexFormat;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Random tokens, step and run IDs, sequential IDs such as {@code GQ-003}, and SHA-256 helpers. */
public final class Ids {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final HexFormat HEX = HexFormat.of();

    private Ids() {
    }

    /** {@code byteCount} random bytes as lower-case hex (twice as many characters). */
    public static String randomHex(int byteCount) {
        byte[] bytes = new byte[byteCount];
        RANDOM.nextBytes(bytes);
        return HEX.formatHex(bytes);
    }

    /** A step token: 32 random hex characters. Only its SHA-256 is stored. */
    public static String token() {
        return randomHex(16);
    }

    /** A step ID such as {@code S-3fa91c0b72de}. */
    public static String stepId() {
        return "S-" + randomHex(6);
    }

    /** A run ID such as {@code R-3fa91c0b72de}. */
    public static String runId() {
        return "R-" + randomHex(6);
    }

    /** The random part of a brief file name: 16 hex characters. */
    public static String briefId() {
        return randomHex(8);
    }

    /** {@code prefix-NNN}, the number padded with zeros to {@code width}. */
    public static String format(String prefix, int number, int width) {
        return prefix + "-" + String.format("%0" + width + "d", number);
    }

    /** The next ID for {@code prefix}: one above the highest existing {@code prefix-<number>}, or number 1. */
    public static String next(String prefix, Collection<String> existing, int width) {
        Pattern p = Pattern.compile("^" + Pattern.quote(prefix) + "-(\\d+)$");
        int max = 0;
        for (String id : existing) {
            if (id == null) {
                continue;
            }
            Matcher m = p.matcher(id);
            if (m.matches()) {
                max = Math.max(max, Integer.parseInt(m.group(1)));
            }
        }
        return format(prefix, max + 1, width);
    }

    public static String sha256(byte[] data) {
        return HEX.formatHex(digest().digest(data));
    }

    public static String sha256(String text) {
        return sha256(text.getBytes(StandardCharsets.UTF_8));
    }

    public static String sha256(Path file) {
        MessageDigest md = digest();
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                md.update(buf, 0, n);
            }
        } catch (IOException e) {
            throw AisdlcException.internal("cannot read " + file + " to hash it: " + e.getMessage(), e);
        }
        return HEX.formatHex(md.digest());
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
