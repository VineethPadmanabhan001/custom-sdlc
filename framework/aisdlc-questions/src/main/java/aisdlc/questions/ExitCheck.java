package aisdlc.questions;

import java.util.ArrayList;
import java.util.List;

/**
 * The stage 4 exit check. It fails while a blocking question is open, while a blocking question is carried as an
 * assumption (that needs an override, N-21), and while a blocking question is stale after a re-ingest (A13), so the
 * engine can record the override.
 */
public record ExitCheck(List<String> openBlocking, List<String> blockingAssumptions, List<String> staleBlocking) {

    public ExitCheck {
        staleBlocking = staleBlocking == null ? List.of() : List.copyOf(staleBlocking);
    }

    /** Slice 1a's form: no stale question. */
    public ExitCheck(List<String> openBlocking, List<String> blockingAssumptions) {
        this(openBlocking, blockingAssumptions, List.of());
    }

    public boolean ok() {
        return openBlocking.isEmpty() && blockingAssumptions.isEmpty() && staleBlocking.isEmpty();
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
        for (String id : staleBlocking) {
            out.add(id + " is blocking and stale: its design chunk or finding changed after a re-ingest; the griller "
                    + "sets its status again");
        }
        return out;
    }
}
