package aisdlc.docs;

import aisdlc.core.ProcessRunner;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;

/**
 * The {@code powershell} route (DD-25): one {@code powershell.exe -Command <inline script>} per hop, running
 * {@code Invoke-WebRequest -UseBasicParsing -UseDefaultCredentials -MaximumRedirection 0 -Method Get}. The script is
 * given on the command line, never as a {@code .ps1} file. It prints sentinel lines
 * ({@code AISDLC-STATUS}, {@code AISDLC-LOCATION}, {@code AISDLC-TYPE}, {@code AISDLC-ERROR}) and writes a text body to
 * a temporary file whose path is part of the command. The jar checks every hop, as for the Java route.
 *
 * <p>The URI was checked by {@link UrlPolicy} before it gets here, so it holds only printable ASCII; a single quote in
 * it is doubled, and the script uses no double quotes, so nothing in the URL can end the string it sits in.
 */
public final class PowerShellRoute implements Route {

    static final String STATUS = "AISDLC-STATUS ";
    static final String LOCATION = "AISDLC-LOCATION ";
    static final String TYPE = "AISDLC-TYPE ";
    static final String ERROR = "AISDLC-ERROR ";

    private final ProcessRunner runner;
    private final int timeoutSeconds;
    private final Path workDir;

    public PowerShellRoute(ProcessRunner runner, int timeoutSeconds, Path workDir) {
        this.runner = runner;
        this.timeoutSeconds = Math.max(1, timeoutSeconds);
        this.workDir = workDir;
    }

    /** The command line for one hop (public so the egress control can be inspected and tested). */
    public static List<String> commandLine(URI uri, Path bodyFile, int timeoutSeconds) {
        return List.of("powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
                script(uri.toASCIIString(), bodyFile.toString(), timeoutSeconds));
    }

    static String script(String url, String bodyFile, int timeoutSeconds) {
        String u = quote(url);
        String f = quote(bodyFile);
        return "$ProgressPreference='SilentlyContinue';$ErrorActionPreference='Stop';"
                + "try{[Net.ServicePointManager]::SecurityProtocol=[Net.SecurityProtocolType]::Tls12}catch{};"
                + "$r=$null;$e=$null;"
                + "try{$r=Invoke-WebRequest -Uri " + u + " -UseBasicParsing -UseDefaultCredentials"
                + " -MaximumRedirection 0 -Method Get -TimeoutSec " + timeoutSeconds
                + " -Headers @{'Accept'='text/html, text/plain;q=0.9';'Accept-Encoding'='identity'}}"
                + "catch{$e=$_;$r=$_.Exception.Response};"
                + "if($null -eq $r){$m='no response';if($e){$m=[string]$e.Exception.Message};"
                + "Write-Output ('" + ERROR + "'+($m -replace '\\s+',' '));exit 3};"
                + "$s=[int]$r.StatusCode;"
                + "$l=$null;try{$l=@($r.Headers['Location'])[0]}catch{};"
                + "if(-not $l){try{$l=[string]$r.Headers.Location}catch{}};"
                + "$t=$null;try{$t=@($r.Headers['Content-Type'])[0]}catch{};"
                + "if(-not $t){try{$t=[string]$r.Content.Headers.ContentType}catch{}};"
                + "if($s -ge 200 -and $s -lt 300 -and $t -like 'text/*'){"
                + "$b=$null;try{$b=$r.RawContentStream.ToArray()}catch{};"
                + "if($null -eq $b){$b=[Text.Encoding]::UTF8.GetBytes([string]$r.Content)};"
                + "[IO.File]::WriteAllBytes(" + f + ",$b)};"
                + "Write-Output ('" + STATUS + "'+$s);"
                + "if($l){Write-Output ('" + LOCATION + "'+$l)};"
                + "if($t){Write-Output ('" + TYPE + "'+$t)}";
    }

    private static String quote(String s) {
        return "'" + s.replace("'", "''") + "'";
    }

    @Override
    public Hop get(URI uri, int maxBodyBytes) throws IOException {
        Path body = Files.createTempFile("aisdlc-docs-", ".body");
        try {
            Files.deleteIfExists(body);
            ProcessRunner.Request request = ProcessRunner.Request
                    .of(commandLine(uri, body, timeoutSeconds), workDir, Duration.ofSeconds(timeoutSeconds + 15L))
                    .separateStderr();
            ProcessRunner.Result result = runner.run(request);
            if (result.notStarted()) {
                throw new IOException("PowerShell could not be started: " + result.startError());
            }
            if (result.timedOut()) {
                throw new IOException("PowerShell did not answer in time");
            }
            Integer status = null;
            String location = null;
            String type = null;
            String error = null;
            for (String line : result.out().split("\n")) {
                String l = line.strip();
                if (l.startsWith(STATUS)) {
                    try {
                        status = Integer.valueOf(l.substring(STATUS.length()).trim());
                    } catch (NumberFormatException e) {
                        status = null;
                    }
                } else if (l.startsWith(LOCATION)) {
                    location = l.substring(LOCATION.length()).trim();
                } else if (l.startsWith(TYPE)) {
                    type = l.substring(TYPE.length()).trim();
                } else if (l.startsWith(ERROR)) {
                    error = l.substring(ERROR.length()).trim();
                }
            }
            if (status == null) {
                throw new IOException(error != null ? error : "PowerShell gave no status (exit " + result.exitCode() + ")");
            }
            boolean success = status >= 200 && status < 300;
            boolean text = type != null && type.toLowerCase(Locale.ROOT).trim().startsWith("text/");
            if (!success || !text || !Files.isRegularFile(body)) {
                return new Hop(status, location, type, null, false);
            }
            long size = Files.size(body);
            byte[] bytes;
            try (var in = Files.newInputStream(body)) {
                bytes = in.readNBytes(maxBodyBytes);
            }
            return new Hop(status, location, type, bytes, size > maxBodyBytes);
        } finally {
            Files.deleteIfExists(body);
        }
    }
}
