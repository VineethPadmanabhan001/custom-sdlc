package aisdlc.deps;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;

/**
 * What the map reads from a POM (T-29): its coordinates, {@code <parent>}, {@code <properties>} and the
 * {@code <dependencyManagement>} entries with {@code <scope>import</scope>}. Read with the JDK's XML parser, with
 * DOCTYPEs and external entities off. Values are as written: a version may still be a property.
 *
 * @param coords     the POM's own coordinates; group and version come from the parent when the POM leaves them out
 * @param parent     the {@code <parent>} element, or null
 * @param properties the {@code <properties>}, in order
 * @param imports    the imported BOMs, in order
 */
public record Pom(Coords coords, String packaging, Coords parent, Map<String, String> properties, List<Coords> imports) {

    private static final Pattern PROPERTY = Pattern.compile("\\$\\{([^}]+)}");
    private static final int MAX_BYTES = 4 * 1024 * 1024;

    public Pom {
        properties = Collections.unmodifiableMap(new LinkedHashMap<>(properties));
        imports = List.copyOf(imports);
    }

    /** Reads a POM file. Throws {@link IllegalArgumentException} with a short reason when it cannot be read as a POM. */
    public static Pom read(Path file) {
        byte[] bytes;
        try {
            if (Files.size(file) > MAX_BYTES) {
                throw new IllegalArgumentException("the POM is larger than " + (MAX_BYTES / 1024 / 1024) + " MB");
            }
            bytes = Files.readAllBytes(file);
        } catch (IOException e) {
            throw new IllegalArgumentException("the POM cannot be read: " + e.getClass().getSimpleName());
        }
        return parse(bytes);
    }

    /** Parses POM bytes. Throws {@link IllegalArgumentException} with a short reason when they are not a POM. */
    public static Pom parse(byte[] bytes) {
        Document doc;
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setFeature("http://xml.org/sax/features/external-general-entities", false);
            f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            f.setXIncludeAware(false);
            f.setExpandEntityReferences(false);
            f.setNamespaceAware(false);
            DocumentBuilder b = f.newDocumentBuilder();
            b.setErrorHandler(new org.xml.sax.helpers.DefaultHandler()); // throws on a fatal error, prints nothing
            doc = b.parse(new ByteArrayInputStream(bytes));
        } catch (ParserConfigurationException | SAXException | IOException | IllegalArgumentException e) {
            throw new IllegalArgumentException("the POM is not well-formed XML");
        }
        Element project = doc.getDocumentElement();
        if (project == null || !name(project).equals("project")) {
            throw new IllegalArgumentException("the file is not a POM (no <project>)");
        }
        Element parentEl = child(project, "parent");
        Coords parent = parentEl == null ? null
                : new Coords(text(parentEl, "groupId"), text(parentEl, "artifactId"), text(parentEl, "version"));
        String g = text(project, "groupId");
        String v = text(project, "version");
        if (parent != null) {
            g = g != null ? g : parent.groupId();
            v = v != null ? v : parent.version();
        }
        String packaging = text(project, "packaging");
        Map<String, String> props = new LinkedHashMap<>();
        Element propsEl = child(project, "properties");
        if (propsEl != null) {
            for (Element p : children(propsEl, null)) {
                props.put(name(p), p.getTextContent() == null ? "" : p.getTextContent().strip());
            }
        }
        List<Coords> imports = new ArrayList<>();
        Element dm = child(project, "dependencyManagement");
        Element deps = dm == null ? null : child(dm, "dependencies");
        if (deps != null) {
            for (Element d : children(deps, "dependency")) {
                if ("import".equals(text(d, "scope"))) {
                    imports.add(new Coords(text(d, "groupId"), text(d, "artifactId"), text(d, "version")));
                }
            }
        }
        return new Pom(new Coords(g, text(project, "artifactId"), v), packaging == null ? "jar" : packaging, parent, props, imports);
    }

    /** The properties this POM's own text may use besides its {@code <properties>}: {@code project.version} and the like. */
    public Map<String, String> builtIns() {
        Map<String, String> m = new LinkedHashMap<>();
        put(m, "project.groupId", coords.groupId());
        put(m, "project.artifactId", coords.artifactId());
        put(m, "project.version", coords.version());
        put(m, "pom.version", coords.version());
        put(m, "version", coords.version());
        if (parent != null) {
            put(m, "project.parent.groupId", parent.groupId());
            put(m, "project.parent.artifactId", parent.artifactId());
            put(m, "project.parent.version", parent.version());
            put(m, "parent.version", parent.version());
        }
        return m;
    }

    private static void put(Map<String, String> m, String k, String v) {
        if (v != null) {
            m.put(k, v);
        }
    }

    /**
     * The value with every {@code ${name}} replaced from the chain (the first map that has the name wins: the POM
     * itself, then its parents), repeated for nested properties. Null when a name is not found, or the text is null.
     */
    public static String resolve(String raw, List<Map<String, String>> chain) {
        if (raw == null) {
            return null;
        }
        String value = raw.strip();
        for (int round = 0; round < 10 && value.contains("${"); round++) {
            Matcher m = PROPERTY.matcher(value);
            StringBuilder sb = new StringBuilder();
            while (m.find()) {
                String found = lookup(m.group(1).strip(), chain);
                if (found == null) {
                    return null;
                }
                m.appendReplacement(sb, Matcher.quoteReplacement(found));
            }
            m.appendTail(sb);
            value = sb.toString();
        }
        return value.contains("${") || value.isEmpty() ? null : value;
    }

    private static String lookup(String name, List<Map<String, String>> chain) {
        for (Map<String, String> m : chain) {
            String v = m.get(name);
            if (v != null) {
                return v;
            }
        }
        return null;
    }

    // ---- DOM helpers ----

    private static String name(Node n) {
        String s = n.getNodeName();
        int colon = s.indexOf(':');
        return colon < 0 ? s : s.substring(colon + 1);
    }

    private static Element child(Element parent, String name) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && name(e).equals(name)) {
                return e;
            }
        }
        return null;
    }

    private static List<Element> children(Element parent, String name) {
        List<Element> out = new ArrayList<>();
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && (name == null || name(e).equals(name))) {
                out.add(e);
            }
        }
        return out;
    }

    private static String text(Element parent, String name) {
        Element e = child(parent, name);
        if (e == null || e.getTextContent() == null) {
            return null;
        }
        String t = e.getTextContent().strip();
        return t.isEmpty() ? null : t;
    }
}
