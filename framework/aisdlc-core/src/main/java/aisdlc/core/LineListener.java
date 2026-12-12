package aisdlc.core;

/** Receives the lines of a running process as they appear (the UI's live panel, a test's probe). */
@FunctionalInterface
public interface LineListener {

    /** One line, without its line break. Called from the thread that reads the process output. */
    void line(String line);
}
