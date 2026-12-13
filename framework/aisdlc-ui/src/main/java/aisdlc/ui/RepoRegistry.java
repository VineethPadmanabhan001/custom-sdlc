package aisdlc.ui;

import aisdlc.core.AisdlcException;
import aisdlc.core.Ids;
import aisdlc.core.Json;
import aisdlc.core.UserHome;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * The repos the UI shows (O-74): the launch repo first, then those in {@code <user home>\repos.json} (1b O-16) that still
 * hold an {@code .aisdlc} folder. Read again on each call, so a repo {@code aisdlc start} lists appears at once.
 *
 * <p>Pages show a repo by its path; URLs carry only its ID (section 3): the first 12 hex characters of the SHA-256 of its
 * normalised absolute path. Normalised means absolute, {@code .} and {@code ..} resolved, separators as {@code /}, and
 * lower case on Windows, where paths ignore case. A raw path never appears in a URL.
 */
@Component
public final class RepoRegistry {

    /** A repo ID in a URL: 12 lower-case hex characters. */
    public static final Pattern ID = Pattern.compile("^[0-9a-f]{12}$");

    /** One repo: its URL ID, its root folder, and whether it is the one the UI was launched for. */
    public record Repo(String id, Path root, boolean launch) {
        /** The path as pages show it. */
        public String path() {
            return root.toString();
        }
    }

    private final UserHome home;
    private final Path launchRepo;

    @Autowired
    public RepoRegistry(UiContext context) {
        this(context.home(), context.launchRepo());
    }

    public RepoRegistry(UserHome home, Path launchRepo) {
        this.home = home;
        this.launchRepo = launchRepo == null ? null : launchRepo.toAbsolutePath().normalize();
    }

    /** The repo's URL ID. */
    public static String idOf(Path root) {
        return Ids.sha256(normalised(root)).substring(0, 12);
    }

    /** The normalised path the ID is made from. */
    static String normalised(Path root) {
        String s = root.toAbsolutePath().normalize().toString().replace('\\', '/');
        return File.separatorChar == '\\' ? s.toLowerCase(Locale.ROOT) : s;
    }

    /** The launch repo first, then the listed repos; each once. */
    public List<Repo> repos() {
        Map<String, Repo> out = new LinkedHashMap<>();
        if (launchRepo != null) {
            out.put(idOf(launchRepo), new Repo(idOf(launchRepo), launchRepo, true));
        }
        for (Path p : listed()) {
            out.putIfAbsent(idOf(p), new Repo(idOf(p), p, false));
        }
        return List.copyOf(out.values());
    }

    /** The repo with this ID, if the UI shows it. */
    public Optional<Repo> find(String id) {
        if (id == null || !ID.matcher(id).matches()) {
            return Optional.empty();
        }
        return repos().stream().filter(r -> r.id().equals(id)).findFirst();
    }

    /** The repo with this ID; a usage error (exit 2, shown as not found) when the UI does not show it. */
    public Repo require(String id) {
        return find(id).orElseThrow(() -> AisdlcException.usage("no repo with ID '" + id + "' is open in this UI"));
    }

    private List<Path> listed() {
        List<Path> out = new ArrayList<>();
        Path file = home.reposJson();
        if (!Files.isRegularFile(file)) {
            return out;
        }
        JsonNode root;
        try {
            root = Json.readTree(file);
        } catch (RuntimeException e) {
            return out;
        }
        for (JsonNode r : root.path("repos")) {
            String p = r.path("path").asText("");
            if (p.isBlank()) {
                continue;
            }
            try {
                Path repo = Path.of(p).toAbsolutePath().normalize();
                if (Files.isDirectory(repo.resolve(".aisdlc"))) {
                    out.add(repo);
                }
            } catch (RuntimeException e) {
                // a path this OS cannot read: skipped
            }
        }
        return out;
    }
}
