package aisdlc.probe;

import aisdlc.install.InstallEnvironment;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Keeps host names, user names and company names out of everything the probe writes (spec 15.3: "Results never hold
 * host names or user names"). The probes put only fixed phrases and numbers in their evidence; this is the second
 * line. It replaces:
 * <ul>
 *   <li>the user name, the computer name and the domain, from the environment, and the last folder of the profile;</li>
 *   <li>the known folders ({@code <user home>}, {@code <profile>}, ...) by their placeholders;</li>
 *   <li>every URL, UNC share and e-mail address;</li>
 *   <li>terms a probe learns on the way (the host of the Maven mirror and its domain), through {@link #learn}.</li>
 * </ul>
 * It is idempotent, and it never throws.
 */
public final class Redactor {

    static final String NAME = "<name>";
    private static final Pattern URL = Pattern.compile("(?i)\\b[a-z][a-z0-9+.-]*://[^\\s\"'<>)\\]]+");
    private static final Pattern UNC = Pattern.compile("\\\\\\\\[^\\s\\\\\"']+(\\\\[^\\s\\\\\"']*)*");
    private static final Pattern EMAIL = Pattern.compile("[\\w.+-]+@[\\w-]+(\\.[\\w-]+)+");
    private static final List<String> ENV_NAMES = List.of("USERNAME", "USER", "LOGNAME", "COMPUTERNAME", "HOSTNAME",
            "USERDOMAIN", "USERDNSDOMAIN", "LOGONSERVER", "CLIENTNAME", "SESSIONNAME");
    private static final List<String> PROXY_NAMES = List.of("HTTP_PROXY", "HTTPS_PROXY", "ALL_PROXY", "NO_PROXY");
    /** Labels of a mirror host that say nothing about a company, so they are not worth hiding. */
    private static final List<String> COMMON_LABELS = List.of("www", "com", "org", "net", "internal", "local", "corp",
            "mirror", "maven", "nexus", "artifactory", "repo", "repository", "proxy");

    private final Map<String, String> folders = new LinkedHashMap<>();
    private final List<String> names = new ArrayList<>();

    /** A redactor that knows the machine's folders and names from the install environment. */
    public static Redactor forEnvironment(InstallEnvironment env) {
        Redactor r = new Redactor();
        r.folder(env.userHome().root(), "<user home>");
        r.folder(env.copilotHome(), "<copilot home>");
        r.folder(env.userProfile(), "<profile>");
        r.folder(env.workDir(), "<work dir>");
        if (env.locations().platformHome() != null) {
            r.folder(env.locations().platformHome(), "<platform home>");
        }
        Function<String, String> lookup = env.env();
        for (String n : ENV_NAMES) {
            r.learn(lookup.apply(n));
        }
        r.learn(System.getProperty("user.name"));
        Path last = env.userProfile().getFileName();
        if (last != null) {
            r.learn(last.toString());
        }
        // the hosts the machine is set up to talk to: the Maven mirror, and the proxy and no-proxy lists
        java.net.URI mirror = MavenSettings.mirrorUrl(env);
        if (mirror != null) {
            r.learnHost(mirror.getHost());
        }
        for (String n : PROXY_NAMES) {
            r.learnHostsIn(lookup.apply(n));
            r.learnHostsIn(lookup.apply(n.toLowerCase(Locale.ROOT)));
        }
        return r;
    }

    /** Replaces the folder, in both slash forms, by the placeholder. */
    public Redactor folder(Path folder, String placeholder) {
        if (folder != null) {
            String s = folder.toAbsolutePath().normalize().toString();
            if (s.length() > 3) {
                folders.put(s, placeholder);
                folders.put(s.replace('\\', '/'), placeholder);
            }
        }
        return this;
    }

    /** Learns a name to hide (ignored when blank or shorter than three characters). */
    public Redactor learn(String term) {
        if (term != null) {
            String t = term.strip();
            if (t.length() >= 3 && names.stream().noneMatch(n -> n.equalsIgnoreCase(t))) {
                names.add(t);
            }
        }
        return this;
    }

    /** Learns a host: the host, its domain, and each label that could name a company. */
    public Redactor learnHost(String host) {
        if (host == null || host.isBlank()) {
            return this;
        }
        String h = host.strip().toLowerCase(Locale.ROOT);
        learn(h);
        int dot = h.indexOf('.');
        if (dot > 0) {
            learn(h.substring(dot + 1));
        }
        String[] labels = h.split("\\.");
        for (int i = 0; i < labels.length - 1; i++) { // the last label is the top-level domain
            String label = labels[i];
            if (label.length() >= 4 && !COMMON_LABELS.contains(label) && !label.chars().allMatch(Character::isDigit)) {
                learn(label);
            }
        }
        return this;
    }

    /** Learns every host in a list such as {@code NO_PROXY} or a proxy URL: separators are commas, semicolons, spaces. */
    public Redactor learnHostsIn(String list) {
        if (list != null) {
            for (String item : list.split("[,;\\s]+")) {
                String h = item.replaceFirst("^[a-zA-Z][a-zA-Z0-9+.-]*://", "").replaceFirst("^[^@/]*@", "").replaceFirst("[:/].*$", "")
                        .replaceFirst("^\\*?\\.", "");
                if (h.contains(".") && !h.chars().allMatch(c -> Character.isDigit(c) || c == '.')) {
                    learnHost(h);
                }
            }
        }
        return this;
    }

    /** The text with every known name, folder and URL replaced. */
    public String redact(String text) {
        if (text == null || text.isEmpty()) {
            return text == null ? "" : text;
        }
        String out = text;
        try {
            List<Map.Entry<String, String>> byLength = new ArrayList<>(folders.entrySet());
            byLength.sort(Comparator.comparingInt((Map.Entry<String, String> e) -> e.getKey().length()).reversed());
            for (Map.Entry<String, String> e : byLength) {
                out = replaceIgnoreCase(out, e.getKey(), e.getValue());
            }
            out = URL.matcher(out).replaceAll("<url>");
            out = UNC.matcher(out).replaceAll("<share>");
            out = EMAIL.matcher(out).replaceAll("<email>");
            List<String> longestFirst = new ArrayList<>(names);
            longestFirst.sort(Comparator.comparingInt(String::length).reversed());
            for (String n : longestFirst) {
                out = Pattern.compile("(?i)(?<![A-Za-z0-9])" + Pattern.quote(n) + "(?![A-Za-z0-9])").matcher(out)
                        .replaceAll(NAME);
            }
        } catch (RuntimeException e) {
            return "<text withheld: it could not be checked for names>";
        }
        return out;
    }

    /** True when the text still holds a name or folder this redactor knows. */
    public boolean leaks(String text) {
        if (text == null) {
            return false;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        for (String n : names) {
            if (Pattern.compile("(?i)(?<![A-Za-z0-9])" + Pattern.quote(n) + "(?![A-Za-z0-9])").matcher(text).find()) {
                return true;
            }
        }
        for (String f : folders.keySet()) {
            if (lower.contains(f.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return URL.matcher(text).find();
    }

    private static String replaceIgnoreCase(String text, String find, String with) {
        return Pattern.compile(Pattern.quote(find), Pattern.CASE_INSENSITIVE).matcher(text)
                .replaceAll(java.util.regex.Matcher.quoteReplacement(with));
    }
}
