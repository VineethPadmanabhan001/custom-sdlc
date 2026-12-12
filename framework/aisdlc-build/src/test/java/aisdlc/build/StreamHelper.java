package aisdlc.build;

/** A child process for the streaming test: prints a line, waits, prints another. */
public final class StreamHelper {

    private StreamHelper() {
    }

    public static void main(String[] args) throws Exception {
        System.out.println("[INFO] --- compiler:3.14.0:compile (default-compile) @ svc ---");
        System.out.flush();
        Thread.sleep(1500);
        System.out.println("[INFO] BUILD SUCCESS");
    }
}
