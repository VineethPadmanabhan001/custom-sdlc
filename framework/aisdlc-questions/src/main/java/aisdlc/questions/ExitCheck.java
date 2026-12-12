package aisdlc.questions;

import java.util.ArrayList;
import java.util.List;

/**
 * The stage 4 exit check. It fails while a blocking question is open, and while a blocking question is carried as an
 * assumption (that needs an override, N-21), so the engine can record the override.
 */
public record ExitCheck(List<String> openBlocking, List<String> blockingAssumptions) {

    public boolean ok() {
        return openBlocking.isEmpty() && blockingAssumptions.isEmpty();
    }

    /** One line for each failure, for people. */
    public List<String> failures() {
        List<String> out = new ArrayList<>();
        for (String id : openBlocking) {
            out.add(id + " is blocking and still open");
        }
        for (String id : blockingAssumptions) {
            out.add(id + " is blocking and carried as an assumption (needs an override with a reason)");
        }
        return out;
    }
}
