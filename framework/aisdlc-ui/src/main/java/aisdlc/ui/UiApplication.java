package aisdlc.ui;

import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * The UI's Spring Boot application: the {@code Start-Class} of the repackaged {@code aisdlc-ui-<v>.jar} (slice 1c,
 * section 14.1).
 *
 * <p>WP27 gives only the class the jar names, so the jar builds with Spring Boot's launcher. WP33 makes {@link #main}
 * start the server on 127.0.0.1 (section 8). Until then {@link #main} prints 1b's placeholder line ({@link Main}) and
 * exits 0, so the installed {@code aisdlc-ui.cmd} keeps working and nothing listens on a port.
 */
@SpringBootApplication
public class UiApplication {

    public static void main(String[] args) {
        System.exit(Main.run(System.out));
    }
}
