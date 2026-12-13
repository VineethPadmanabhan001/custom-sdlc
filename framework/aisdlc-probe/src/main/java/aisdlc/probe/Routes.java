package aisdlc.probe;

import aisdlc.core.ProcessRunner;
import aisdlc.docs.JavaRoute;
import aisdlc.docs.PowerShellRoute;
import aisdlc.docs.Route;
import java.nio.file.Path;

/** Where check 16 gets its two routes from (DD-25), so a test can pass a fake {@link Route}. */
public interface Routes {

    /** The {@code java} route: {@code HttpURLConnection} with the system proxies on. */
    Route java(int timeoutSeconds);

    /** The {@code powershell} route: one inline {@code powershell.exe -Command} per hop. */
    Route powershell(ProcessRunner runner, int timeoutSeconds, Path workDir);

    /** The real routes. */
    static Routes real() {
        return new Routes() {
            @Override
            public Route java(int timeoutSeconds) {
                return JavaRoute.system(timeoutSeconds);
            }

            @Override
            public Route powershell(ProcessRunner runner, int timeoutSeconds, Path workDir) {
                return new PowerShellRoute(runner, timeoutSeconds, workDir);
            }
        };
    }
}
