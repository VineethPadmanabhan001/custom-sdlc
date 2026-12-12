package aisdlc.vcs;

import aisdlc.core.AisdlcException;
import java.util.List;

/**
 * A restack hit a merge conflict. The rebase was aborted and nothing was pushed for the branch; the developer resolves
 * it by hand (the step answers {@code human resolve-conflict}). Exit 3.
 */
public class RestackConflictException extends AisdlcException {

    private static final long serialVersionUID = 1L;

    private final String branch;
    private final List<String> files;

    public RestackConflictException(String branch, List<String> files, String message) {
        super(REFUSED, message);
        this.branch = branch;
        this.files = List.copyOf(files);
    }

    public String branch() {
        return branch;
    }

    public List<String> files() {
        return files;
    }
}
