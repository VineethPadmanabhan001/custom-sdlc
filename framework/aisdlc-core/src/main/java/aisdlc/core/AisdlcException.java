package aisdlc.core;

/**
 * An error that ends a command with a given exit code.
 *
 * <p>Exit codes: 0 ok; 1 a check failed (the message should carry the {@code --override} hint);
 * 2 usage; 3 refused (wrong token, lease held elsewhere, locked file, not allowed now); 4 internal error.
 */
public class AisdlcException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public static final int OK = 0;
    public static final int CHECK_FAILED = 1;
    public static final int USAGE = 2;
    public static final int REFUSED = 3;
    public static final int INTERNAL = 4;

    private final int exitCode;

    public AisdlcException(int exitCode, String message) {
        super(message);
        this.exitCode = exitCode;
    }

    public AisdlcException(int exitCode, String message, Throwable cause) {
        super(message, cause);
        this.exitCode = exitCode;
    }

    public int exitCode() {
        return exitCode;
    }

    /** Exit 1: a check failed. */
    public static AisdlcException checkFailed(String message) {
        return new AisdlcException(CHECK_FAILED, message);
    }

    /** Exit 2: wrong use of a command. */
    public static AisdlcException usage(String message) {
        return new AisdlcException(USAGE, message);
    }

    /** Exit 3: refused (wrong token, lease held elsewhere, locked file, not allowed now). */
    public static AisdlcException refused(String message) {
        return new AisdlcException(REFUSED, message);
    }

    /** Exit 4: internal error. */
    public static AisdlcException internal(String message, Throwable cause) {
        return new AisdlcException(INTERNAL, message, cause);
    }

    public static AisdlcException internal(String message) {
        return new AisdlcException(INTERNAL, message);
    }
}
