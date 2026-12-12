package aisdlc.vcs;

import aisdlc.core.AisdlcException;

/** A push or fetch git refused or could not finish (exit 4). The message is git's own, for {@code stop infrastructure}. */
public class PushFailedException extends AisdlcException {

    private static final long serialVersionUID = 1L;

    private final boolean staleLease;

    public PushFailedException(String message, boolean staleLease) {
        super(INTERNAL, message);
        this.staleLease = staleLease;
    }

    /** True when the remote branch moved since this clone last saw it, so the lease refused the force push. */
    public boolean staleLease() {
        return staleLease;
    }
}
