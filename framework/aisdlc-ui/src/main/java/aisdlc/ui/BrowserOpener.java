package aisdlc.ui;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * Opens the developer's browser at a launch address (section 8.2, step 5; O-72). Tests pass a fake; no test opens a real
 * browser.
 */
@FunctionalInterface
public interface BrowserOpener {

    /**
     * Opens the browser at {@code url}, an {@code http://127.0.0.1:<port>/...} address.
     *
     * @throws IOException when the browser cannot be started
     */
    void open(String url) throws IOException;

    /** The system's opener: {@code rundll32.exe url.dll,FileProtocolHandler <url>} on Windows, else xdg-open or open. */
    static BrowserOpener system() {
        return url -> start(command(url, System.getProperty("os.name", "")));
    }

    /**
     * The command line for one OS, with the address as one argument. It runs through {@code ProcessBuilder}, never a
     * shell, so nothing in the address is interpreted (O-72).
     */
    static List<String> command(String url, String osName) {
        if (!url.startsWith("http://127.0.0.1:")) {
            throw new IllegalArgumentException("the UI opens only its own loopback address");
        }
        String os = osName.toLowerCase(Locale.ROOT);
        if (os.startsWith("windows")) {
            return List.of("rundll32.exe", "url.dll,FileProtocolHandler", url);
        }
        if (os.startsWith("mac")) {
            return List.of("open", url);
        }
        return List.of("xdg-open", url);
    }

    private static void start(List<String> command) throws IOException {
        Process p = new ProcessBuilder(command).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        try {
            // rundll32 hands the address to the browser and ends; a browser that stays up is not waited for
            p.waitFor(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
