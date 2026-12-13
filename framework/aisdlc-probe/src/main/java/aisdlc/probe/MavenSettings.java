package aisdlc.probe;

import aisdlc.install.InstallEnvironment;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/** Reads the Maven mirror's base URL from {@code settings.xml}: the mirror whose {@code mirrorOf} is {@code *}. */
public final class MavenSettings {

    private MavenSettings() {
    }

    /** The settings files doctor looks at: the user's, then Maven's own (from {@code MAVEN_HOME} or {@code M2_HOME}). */
    public static List<Path> files(InstallEnvironment env) {
        List<Path> files = new ArrayList<>();
        files.add(env.userProfile().resolve(".m2").resolve("settings.xml"));
        for (String n : List.of("MAVEN_HOME", "M2_HOME")) {
            String v = env.env().apply(n);
            if (v != null && !v.isBlank()) {
                files.add(Path.of(v).resolve("conf").resolve("settings.xml"));
                break;
            }
        }
        return files;
    }

    /** The URL of the first catch-all mirror found, or null. Only an {@code http} or {@code https} URL counts. */
    public static URI mirrorUrl(InstallEnvironment env) {
        for (Path f : files(env)) {
            URI u = mirrorUrl(f);
            if (u != null) {
                return u;
            }
        }
        return null;
    }

    public static URI mirrorUrl(Path settings) {
        if (!Files.isRegularFile(settings)) {
            return null;
        }
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setExpandEntityReferences(false);
            javax.xml.parsers.DocumentBuilder builder = f.newDocumentBuilder();
            builder.setErrorHandler(null); // a damaged file is "no mirror", not a line on stderr
            Document d = builder.parse(settings.toFile());
            NodeList mirrors = d.getElementsByTagName("mirror");
            for (int i = 0; i < mirrors.getLength(); i++) {
                Element m = (Element) mirrors.item(i);
                String of = text(m, "mirrorOf");
                String url = text(m, "url");
                if ("*".equals(of) && url != null) {
                    URI u = URI.create(url.strip());
                    String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(java.util.Locale.ROOT);
                    if ((scheme.equals("http") || scheme.equals("https")) && u.getHost() != null
                            && url.chars().allMatch(c -> c > 32 && c < 127)) {
                        return u;
                    }
                }
            }
        } catch (Exception e) {
            return null;
        }
        return null;
    }

    private static String text(Element parent, String tag) {
        NodeList n = parent.getElementsByTagName(tag);
        return n.getLength() == 0 ? null : n.item(0).getTextContent().strip();
    }
}
