package aisdlc.ui;

import aisdlc.ui.security.ServerPort;
import java.io.PrintStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.web.server.context.WebServerInitializedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.stereotype.Component;

/**
 * Once the server listens (section 8.2, steps 4 to 6):
 * <ol>
 *   <li>the Host and Origin checks learn the port;</li>
 *   <li>launch files left from an earlier instance are deleted, and {@code instance.json} is written;</li>
 *   <li>the start token is made, and the browser is opened at {@code http://127.0.0.1:<port>/launch?t=<token>}. The token
 *       is in that address only (R-23). It is printed only with {@code --no-browser};</li>
 *   <li>one line is printed: where the UI runs, and how to stop it. No token.</li>
 * </ol>
 */
@Component
public class UiStartup implements ApplicationListener<WebServerInitializedEvent> {

    private static final Logger LOG = LoggerFactory.getLogger(UiStartup.class);

    private final UiContext context;
    private final ServerPort serverPort;
    private final LaunchTokens tokens;
    private final InstanceFile instance;

    public UiStartup(UiContext context, ServerPort serverPort, LaunchTokens tokens) {
        this.context = context;
        this.serverPort = serverPort;
        this.tokens = tokens;
        this.instance = new InstanceFile(context.home());
    }

    /** {@code http://127.0.0.1:<port>/}. */
    public static String address(int port) {
        return "http://" + ServerPort.LOOPBACK + ":" + port + "/";
    }

    /** The launch address of a token (8.2, step 5). */
    public static String launchAddress(int port, String token) {
        return address(port) + "launch?t=" + token;
    }

    /** The line printed when the UI runs (8.2, step 6). */
    public static String runningLine(int port) {
        return "aisdlc UI running at " + address(port) + " (close this window to stop it)";
    }

    @Override
    public void onApplicationEvent(WebServerInitializedEvent event) {
        if (event.getApplicationContext().getServerNamespace() != null) {
            return; // not the application's own server
        }
        int port = event.getWebServer().getPort();
        serverPort.set(port);
        tokens.clearLaunchFiles();
        instance.write(new InstanceFile.Instance(ProcessHandle.current().pid(), port, context.version(),
                context.clock().iso()));
        String token = tokens.newStartToken();
        PrintStream out = context.out();
        if (context.printLaunchUrl()) {
            out.println("Open this address in your browser: " + launchAddress(port, token));
        } else {
            try {
                context.browser().open(launchAddress(port, token));
            } catch (Exception e) {
                LOG.warn("the browser could not be opened: {}", e.getClass().getSimpleName());
                out.println("The browser could not be opened. Run `aisdlc-ui --no-browser` in another window to print "
                        + "an address to open.");
            }
        }
        out.println(runningLine(port));
        out.flush();
        LOG.info("listening on {}:{}", ServerPort.LOOPBACK, port);
    }
}
