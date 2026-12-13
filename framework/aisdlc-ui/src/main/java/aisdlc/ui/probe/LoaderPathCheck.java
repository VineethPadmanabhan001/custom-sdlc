package aisdlc.ui.probe;

import aisdlc.core.Json;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code aisdlc-ui --check-loader-path} (slice 1c, laptop check L14; section 14.2): does the packaged jar honour
 * {@code -Dloader.path=<folder>}? Spring Boot's {@code PropertiesLauncher} adds {@code loader.path} entries to the class
 * path; a folder is the question for Boot 4 (if it is not taken, {@code loader.path} would have to name the engine JAR
 * file itself). The mode looks for the resource {@value #MARKER} through the class loader the jar started with, prints one
 * JSON line and exits: 0 when the marker is there, 1 when it is not. It starts no server, reads no setting and needs no
 * engine, so a test puts a marker jar in a folder and runs the real UI jar with {@code -Dloader.path=<folder>}.
 */
public final class LoaderPathCheck {

    /** The resource a marker jar holds. Its first line is shown. */
    public static final String MARKER = "META-INF/aisdlc-loader-marker.txt";
    public static final String PROPERTY = "loader.path";

    /** The answer: {@code ok} is true when the marker was found. */
    public record Result(boolean ok, Map<String, Object> json) {

        public String text() {
            return Json.compact(json);
        }
    }

    private LoaderPathCheck() {
    }

    /** Looks through the UI's own class loader, as {@code UiLauncher} runs it. */
    public static Result run() {
        return run(LoaderPathCheck.class.getClassLoader(), System.getProperty(PROPERTY));
    }

    /** Looks for the marker through {@code loader}; {@code loaderPath} is the property's value, or null. */
    public static Result run(ClassLoader loader, String loaderPath) {
        List<String> where = new ArrayList<>();
        String first = null;
        try {
            for (URL url : Collections.list(loader.getResources(MARKER))) {
                where.add(url.toString());
                if (first == null) {
                    java.net.URLConnection c = url.openConnection();
                    c.setUseCaches(false); // no cached JarFile: the jar can be deleted afterwards (Windows)
                    try (InputStream in = c.getInputStream()) {
                        first = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().findFirst().orElse("");
                    }
                }
            }
        } catch (IOException e) {
            where.add("could not read: " + e.getMessage());
        }
        boolean found = first != null;
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("schema", UiProbe.SCHEMA);
        json.put("ok", found);
        json.put("loaderPath", loaderPath);
        json.put("marker", MARKER);
        json.put("found", found);
        json.put("text", first);
        json.put("locations", where);
        return new Result(found, json);
    }
}
