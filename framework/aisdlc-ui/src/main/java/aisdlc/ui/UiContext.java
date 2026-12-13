package aisdlc.ui;

import aisdlc.core.Clock;
import aisdlc.core.Locations;
import aisdlc.core.UserHome;
import java.io.PrintStream;
import java.nio.file.Path;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * What the launcher decided before Spring started, shared with every bean of the shell (section 8.2). {@link UiLauncher}
 * registers one instance in the application context; tests supply their own, with a temp user home, a fake browser
 * opener and a recording exit.
 *
 * @param home           the user home (never the real one in tests)
 * @param locations      platform home, team kit and user home, as the repos' engines use them
 * @param clock          the clock of tokens, files and timestamps
 * @param settings       the {@code ui.*} settings, already valid
 * @param port           the port to listen on: {@code --port}, else {@code ui.port}; 0 is a free port
 * @param launchRepo     the repo the UI opens first ({@code --repo}, else the current git repo), or null
 * @param version        the UI's version
 * @param printLaunchUrl true with {@code --no-browser} (or {@code ui.openBrowser: false}): print the launch address
 *                       instead of opening it. Only then is the start token printed (R-23)
 * @param browser        opens the browser
 * @param out            where the launch lines go (the UI's console window)
 * @param exit           ends the process after {@code POST /shutdown}
 */
public record UiContext(UserHome home, Locations locations, Clock clock, UiSettings settings, int port,
                        Path launchRepo, String version, boolean printLaunchUrl, BrowserOpener browser,
                        PrintStream out, UiExit exit) {

    /** The bean name the launcher registers this under. */
    public static final String BEAN = "aisdlcUiContext";

    /** Ends the process once the shutdown steps have run. */
    @FunctionalInterface
    public interface UiExit {
        void exit(ConfigurableApplicationContext context);
    }
}
