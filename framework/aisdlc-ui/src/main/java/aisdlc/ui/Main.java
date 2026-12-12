package aisdlc.ui;

import java.io.PrintStream;

/**
 * The placeholder of the UI jar (WP23, spec 15.5). It says the UI is not here yet and exits 0, so setup can install
 * {@code aisdlc-ui.cmd} and the three artefacts have one shape from the first release. Slice 1c replaces it with the
 * Spring Boot application.
 */
public final class Main {

    /** The one line the placeholder prints. */
    public static final String MESSAGE = "The aisdlc UI comes in a later version.";

    private Main() {
    }

    public static void main(String[] args) {
        System.exit(run(System.out));
    }

    /** Prints the message and returns the exit code (0). */
    public static int run(PrintStream out) {
        out.print(MESSAGE + "\n");
        out.flush();
        return 0;
    }
}
