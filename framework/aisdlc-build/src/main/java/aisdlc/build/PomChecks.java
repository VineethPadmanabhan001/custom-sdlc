package aisdlc.build;

import aisdlc.core.Git;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/**
 * The POM checks of spec 9.4. Each {@code pom.xml} in the tree is compared with its version at a base commit (the work's
 * {@code startCommit}, or HEAD for a precheck outside a task):
 * <ul>
 *   <li>added {@code <repositories>} or {@code <pluginRepositories>}: {@code addedRepositories} (red, kind
 *       {@code pom-repository}, DD-15);</li>
 *   <li>changes to the Surefire or Failsafe configuration ({@code skip}, {@code skipTests}, {@code skipITs},
 *       {@code excludes}, {@code testFailureIgnore}, {@code includes}) or to the properties {@code maven.test.skip},
 *       {@code skipTests}, {@code skipITs} (and {@code maven.test.failure.ignore}): {@code testConfigChanges}, each a key
 *       such as {@code pom.xml#surefire:skipTests=true}; red until accepted, like skipped tests.</li>
 * </ul>
 * An explicit {@code false} on a switch is not a change.
 *
 * <p>Review finding A4: Maven also reads settings outside the POM, and a POM the parser here cannot read shows nothing.
 * So these are test-configuration changes too, red until accepted, each keyed with a short hash of the new content:
 * <ul>
 *   <li>any change under {@code .mvn/} (such as {@code maven.config} with {@code -DskipTests}, a settings file, the
 *       extensions, the wrapper's properties) and to {@code mvnw} or {@code mvnw.cmd}: {@code .mvn/maven.config#added:...},
 *       {@code #changed:...} or {@code #deleted}. Files git ignores are left out, except the ones Maven reads itself;</li>
 *   <li>a changed {@code pom.xml} the parser rejects: {@code pom.xml#unreadable:...}.</li>
 * </ul>
 */
public final class PomChecks {

    /** The build-settings files outside the POM: the {@code .mvn} folder and the wrapper scripts. */
    private static final List<String> BUILD_SETTINGS = List.of(".mvn", "mvnw", "mvnw.cmd");
    /** The files Maven and the wrapper read themselves: checked even when git ignores them. */
    private static final List<String> MAVEN_READS = List.of(".mvn/maven.config", ".mvn/jvm.config", ".mvn/extensions.xml",
            ".mvn/wrapper/maven-wrapper.properties", "mvnw", "mvnw.cmd");
    private static final Set<String> SKIP_DIRS = Set.of(".git", "target", "node_modules", ".aisdlc", ".idea", ".vscode");
    private static final Set<String> TEST_PLUGINS = Set.of("maven-surefire-plugin", "maven-failsafe-plugin");
    private static final Set<String> PLUGIN_KEYS =
            Set.of("skip", "skipTests", "skipITs", "excludes", "testFailureIgnore", "includes");
    private static final Set<String> SWITCH_KEYS = Set.of("skip", "skipTests", "skipITs", "testFailureIgnore");
    private static final Set<String> PROPERTY_KEYS =
            Set.of("maven.test.skip", "skipTests", "skipITs", "maven.test.failure.ignore");

    /**
     * What the check found. {@code changedPoms} lists every pom.xml, and every build-settings file, whose text differs
     * from the base.
     */
    public record Findings(List<String> addedRepositories, List<String> testConfigChanges, List<String> changedPoms) {

        public boolean pomChanged() {
            return !changedPoms.isEmpty();
        }

        public static Findings none() {
            return new Findings(List.of(), List.of(), List.of());
        }
    }

    private PomChecks() {
    }

    /** Compares every pom.xml under {@code root} with its text at {@code baseCommit} (null: nothing to compare with). */
    public static Findings check(Path root, Git git, String baseCommit) {
        if (baseCommit == null) {
            return Findings.none();
        }
        List<String> repos = new ArrayList<>();
        List<String> config = new ArrayList<>();
        List<String> changed = new ArrayList<>();
        for (String rel : poms(root)) {
            String now = normalize(read(root.resolve(rel)));
            Git.Result old = git.exec("show", baseCommit + ":" + rel);
            String before = old.exitCode() == 0 ? normalize(old.out()) : null;
            if (now == null || now.equals(before)) {
                continue;
            }
            changed.add(rel);
            Info nowInfo = parse(now);
            if (nowInfo == null) {
                // Maven may read what this parser refuses (a DOCTYPE, an HTML entity): nothing in it can be checked
                config.add(rel + "#unreadable:" + shortHash(now));
                continue;
            }
            Info parsedBefore = before == null ? null : parse(before);
            Info oldInfo = parsedBefore == null ? new Info() : parsedBefore;
            for (String r : nowInfo.repositories) {
                if (!oldInfo.repositories.contains(r)) {
                    repos.add(rel + ": " + r);
                }
            }
            for (String c : nowInfo.testConfig) {
                if (!oldInfo.testConfig.contains(c)) {
                    config.add(rel + "#" + c);
                }
            }
        }
        buildSettings(root, git, baseCommit, config, changed);
        return new Findings(repos, config, changed);
    }

    /** Compares the build-settings files with the base: added, changed (line endings aside) or deleted. */
    private static void buildSettings(Path root, Git git, String baseCommit, List<String> config, List<String> changed) {
        Set<String> files = new java.util.TreeSet<>();
        List<String> lsTree = new ArrayList<>(List.of("ls-tree", "-r", "--name-only", baseCommit, "--"));
        lsTree.addAll(BUILD_SETTINGS);
        files.addAll(lines(git.exec(lsTree.toArray(new String[0]))));
        List<String> lsFiles = new ArrayList<>(List.of("ls-files", "--cached", "--others", "--exclude-standard", "--"));
        lsFiles.addAll(BUILD_SETTINGS);
        files.addAll(lines(git.exec(lsFiles.toArray(new String[0]))));
        for (String rel : MAVEN_READS) {
            if (Files.isRegularFile(root.resolve(rel))) {
                files.add(rel);
            }
        }
        for (String rel : files) {
            Path file = root.resolve(rel);
            String now = Files.isRegularFile(file) ? normalize(read(file)) : null;
            Git.Result old = git.exec("show", baseCommit + ":" + rel);
            String before = old.exitCode() == 0 ? normalize(old.out()) : null;
            if (java.util.Objects.equals(now, before)) {
                continue;
            }
            changed.add(rel);
            config.add(rel + (now == null ? "#deleted" : (before == null ? "#added:" : "#changed:") + shortHash(now)));
        }
    }

    private static List<String> lines(Git.Result r) {
        List<String> out = new ArrayList<>();
        if (r.exitCode() == 0) {
            for (String l : r.out().split("\n")) {
                if (!l.isBlank()) {
                    out.add(l.strip());
                }
            }
        }
        return out;
    }

    private static String shortHash(String text) {
        return aisdlc.core.Ids.sha256(text).substring(0, 12);
    }

    private static List<String> poms(Path root) {
        List<String> out = new ArrayList<>();
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    return !dir.equals(root) && SKIP_DIRS.contains(dir.getFileName().toString())
                            ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (file.getFileName().toString().equals("pom.xml")) {
                        out.add(root.relativize(file).toString().replace('\\', '/'));
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            // what was found so far
        }
        out.sort(null);
        return out;
    }

    private static String normalize(String text) {
        return text == null ? null : text.replace("\r\n", "\n");
    }

    private static String read(Path file) {
        try {
            return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    private static final class Info {
        final Set<String> repositories = new LinkedHashSet<>();
        final Set<String> testConfig = new LinkedHashSet<>();
    }

    /** The repositories and test switches of a POM; null when the parser refuses it. */
    private static Info parse(String xml) {
        Info info = new Info();
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setFeature("http://xml.org/sax/features/external-general-entities", false);
            f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            f.setXIncludeAware(false);
            f.setExpandEntityReferences(false);
            DocumentBuilder b = f.newDocumentBuilder();
            Document doc = b.parse(new ByteArrayInputStream(xml.replace("﻿", "").getBytes(StandardCharsets.UTF_8)));
            walk(doc.getDocumentElement(), info);
        } catch (ParserConfigurationException | SAXException | IOException e) {
            return null;
        }
        return info;
    }

    private static void walk(Element e, Info info) {
        String name = e.getTagName();
        Element parent = e.getParentNode() instanceof Element p ? p : null;
        String parentName = parent == null ? "" : parent.getTagName();
        if (name.equals("repository") && parentName.equals("repositories")
                || name.equals("pluginRepository") && parentName.equals("pluginRepositories")) {
            String id = text(child(e, "id"));
            String url = text(child(e, "url"));
            info.repositories.add((name.equals("pluginRepository") ? "plugin repository " : "repository ") + id + " " + url);
        } else if (name.equals("plugin") && TEST_PLUGINS.contains(text(child(e, "artifactId")))) {
            String plugin = text(child(e, "artifactId")).equals("maven-surefire-plugin") ? "surefire" : "failsafe";
            collectPluginKeys(e, plugin, info);
        } else if (name.equals("properties")) {
            for (Element p : children(e)) {
                if (PROPERTY_KEYS.contains(p.getTagName()) && !isFalse(text(p))) {
                    info.testConfig.add("property:" + p.getTagName() + "=" + text(p));
                }
            }
        }
        for (Element c : children(e)) {
            walk(c, info);
        }
    }

    /** Looks at every {@code configuration} below the plugin (its own and its executions'). */
    private static void collectPluginKeys(Element plugin, String label, Info info) {
        for (Element el : descendants(plugin)) {
            if (!el.getTagName().equals("configuration")) {
                continue;
            }
            for (Element key : children(el)) {
                String k = key.getTagName();
                if (!PLUGIN_KEYS.contains(k)) {
                    continue;
                }
                String value = children(key).isEmpty() ? text(key) : joinChildren(key);
                if (SWITCH_KEYS.contains(k) && isFalse(value)) {
                    continue;
                }
                info.testConfig.add(label + ":" + k + "=" + value);
            }
        }
    }

    private static String joinChildren(Element e) {
        List<String> parts = new ArrayList<>();
        for (Element c : children(e)) {
            parts.add(text(c));
        }
        return String.join(",", parts);
    }

    private static boolean isFalse(String v) {
        return v.equalsIgnoreCase("false");
    }

    private static Element child(Element e, String name) {
        for (Element c : children(e)) {
            if (c.getTagName().equals(name)) {
                return c;
            }
        }
        return null;
    }

    private static String text(Element e) {
        return e == null ? "" : e.getTextContent().strip();
    }

    private static List<Element> children(Element e) {
        List<Element> out = new ArrayList<>();
        NodeList nl = e.getChildNodes();
        for (int i = 0; i < nl.getLength(); i++) {
            if (nl.item(i).getNodeType() == Node.ELEMENT_NODE) {
                out.add((Element) nl.item(i));
            }
        }
        return out;
    }

    private static List<Element> descendants(Element e) {
        List<Element> out = new ArrayList<>();
        for (Element c : children(e)) {
            out.add(c);
            out.addAll(descendants(c));
        }
        return out;
    }
}
