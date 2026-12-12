package aisdlc.core;

/** The state file changed since it was read (a stale revision). Exit code 3. */
public class ConflictException extends AisdlcException {

    private static final long serialVersionUID = 1L;

    public ConflictException(String message) {
        super(REFUSED, message);
    }
}
