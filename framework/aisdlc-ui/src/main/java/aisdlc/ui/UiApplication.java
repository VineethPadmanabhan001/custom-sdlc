package aisdlc.ui;

import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * The UI's Spring Boot application: the {@code Start-Class} of the repackaged {@code aisdlc-ui-<v>.jar} (slice 1c,
 * section 14.1). {@link #main} runs {@link UiLauncher}: {@code --version} prints the version and exits 0 without a
 * server; a second launch hands over to the running UI and exits 0; otherwise the server starts on 127.0.0.1 and runs
 * until it is stopped (section 8).
 *
 * <p>This class declares no beans: a screen's {@code @WebMvcTest} slice uses it as its configuration, and must not get
 * the shell's beans through it.
 */
@SpringBootApplication
public class UiApplication {

    public static void main(String[] args) {
        UiLauncher.Outcome outcome = UiLauncher.system().launch(args);
        if (outcome instanceof UiLauncher.Exited exited) {
            System.exit(exited.code());
        }
        // Running: Tomcat's threads keep the process up until Stop the UI or Ctrl+C
    }
}
