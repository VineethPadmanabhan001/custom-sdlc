package aisdlc.contract;

import aisdlc.core.AisdlcException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Edits a service's {@code pom.xml} as text, so the rest of the file keeps its formatting: adds the validator's version
 * property and its test-scope dependency, once. Elements are found by scanning tags (comments are masked), so a
 * {@code <dependencies>} inside {@code dependencyManagement}, a profile or a plugin is never taken for the project's own.
 */
final class PomEditor {

    static final String GROUP = "com.atlassian.oai";
    static final String ARTIFACT = "swagger-request-validator-core";
    static final String PROPERTY = "swagger-request-validator.version";

    private static final Pattern TAG = Pattern.compile("<(/?)([A-Za-z_][\\w.-]*)((?:\"[^\"]*\"|'[^']*'|[^>\"'])*?)(/?)>");

    private String text;
    private final String newline;

    PomEditor(String pomText) {
        this.text = pomText;
        this.newline = pomText.contains("\r\n") ? "\r\n" : "\n";
    }

    String text() {
        return text;
    }

    /** What an edit did. */
    record Change(boolean propertyAdded, boolean dependencyAdded) {
        boolean any() {
            return propertyAdded || dependencyAdded;
        }
    }

    /** An element found by the scan: offsets of its start tag, the end of its start tag, and the start and end of its end tag. */
    private record El(String name, int start, int innerStart, int innerEnd, int end, int depth) {
    }

    Change addValidator(String version) {
        boolean prop = addProperty(version);
        boolean dep = addDependency();
        return new Change(prop, dep);
    }

    private boolean addProperty(String version) {
        List<El> els = scan();
        El project = project(els);
        El props = child(els, project, "properties");
        String line = "<" + PROPERTY + ">" + version + "</" + PROPERTY + ">";
        if (props != null) {
            for (El e : els) {
                if (e.depth() == 2 && e.name().equals(PROPERTY) && e.start() >= props.innerStart() && e.end() <= props.innerEnd()) {
                    return false;
                }
            }
            insertInside(props, line);
            return true;
        }
        El deps = child(els, project, "dependencies");
        String block = "<properties>" + newline + indentUnit() + line + newline + "</properties>";
        insertBefore(deps != null ? deps.start() : project.innerEnd(), block, project);
        return true;
    }

    private boolean addDependency() {
        List<El> els = scan();
        El project = project(els);
        El deps = child(els, project, "dependencies");
        if (deps != null) {
            String masked = mask(text);
            for (El d : els) {
                if (d.depth() == 2 && d.name().equals("dependency") && d.start() >= deps.innerStart() && d.end() <= deps.innerEnd()) {
                    String body = masked.substring(d.innerStart(), d.innerEnd());
                    if (hasElement(body, "groupId", GROUP) && hasElement(body, "artifactId", ARTIFACT)) {
                        return false;
                    }
                }
            }
        }
        String u = indentUnit();
        String dep = "<dependency>" + newline
                + u + "<groupId>" + GROUP + "</groupId>" + newline
                + u + "<artifactId>" + ARTIFACT + "</artifactId>" + newline
                + u + "<version>${" + PROPERTY + "}</version>" + newline
                + u + "<scope>test</scope>" + newline
                + "</dependency>";
        if (deps != null) {
            insertInside(deps, dep);
        } else {
            insertBefore(project.innerEnd(), "<dependencies>" + newline + prefixAll(dep, u) + newline + "</dependencies>", project);
        }
        return true;
    }

    // ---- scanning ----

    private List<El> scan() {
        String masked = mask(text);
        Matcher m = TAG.matcher(masked);
        List<El> out = new ArrayList<>();
        List<int[]> open = new ArrayList<>();
        List<String> names = new ArrayList<>();
        while (m.find()) {
            boolean closing = !m.group(1).isEmpty();
            boolean selfClosing = !m.group(4).isEmpty();
            String name = m.group(2);
            if (selfClosing) {
                continue;
            }
            if (!closing) {
                open.add(new int[] {m.start(), m.end()});
                names.add(name);
            } else {
                if (open.isEmpty() || !names.get(names.size() - 1).equals(name)) {
                    throw AisdlcException.usage("pom.xml is not well formed: unexpected </" + name + "> at offset " + m.start());
                }
                int[] o = open.remove(open.size() - 1);
                names.remove(names.size() - 1);
                out.add(new El(name, o[0], o[1], m.start(), m.end(), open.size()));
            }
        }
        if (!open.isEmpty()) {
            throw AisdlcException.usage("pom.xml is not well formed: <" + names.get(names.size() - 1) + "> is never closed");
        }
        return out;
    }

    /** The text with comments, CDATA sections and processing instructions blanked out (same length, same offsets). */
    private static String mask(String s) {
        StringBuilder sb = new StringBuilder(s);
        Matcher m = Pattern.compile("<!--.*?-->|<!\\[CDATA\\[.*?]]>|<\\?.*?\\?>|<!DOCTYPE[^>]*>", Pattern.DOTALL).matcher(s);
        while (m.find()) {
            for (int i = m.start(); i < m.end(); i++) {
                if (sb.charAt(i) != '\n' && sb.charAt(i) != '\r') {
                    sb.setCharAt(i, ' ');
                }
            }
        }
        return sb.toString();
    }

    private static El project(List<El> els) {
        for (El e : els) {
            if (e.depth() == 0 && e.name().equals("project")) {
                return e;
            }
        }
        throw AisdlcException.usage("pom.xml has no <project> element");
    }

    private static El child(List<El> els, El parent, String name) {
        for (El e : els) {
            if (e.depth() == parent.depth() + 1 && e.name().equals(name) && e.start() >= parent.innerStart() && e.end() <= parent.innerEnd()) {
                return e;
            }
        }
        return null;
    }

    private static boolean hasElement(String body, String name, String value) {
        return Pattern.compile("<" + name + ">\\s*" + Pattern.quote(value) + "\\s*</" + name + ">").matcher(body).find();
    }

    // ---- inserting ----

    private String indentUnit() {
        return text.contains("\n\t") ? "\t" : "  ";
    }

    private String prefixAll(String block, String indent) {
        return indent + block.replace(newline, newline + indent);
    }

    /** Puts {@code element} as the last child of {@code parent}, on its own line, one level deeper than the end tag. */
    private void insertInside(El parent, String element) {
        String closeIndent = lineIndent(parent.innerEnd());
        String child = prefixAll(element, closeIndent + indentUnit());
        int lineStart = lineStart(parent.innerEnd());
        if (text.substring(lineStart, parent.innerEnd()).isBlank()) {
            text = text.substring(0, lineStart) + child + newline + text.substring(lineStart);
        } else {
            text = text.substring(0, parent.innerEnd()) + newline + child + newline + closeIndent + text.substring(parent.innerEnd());
        }
    }

    /** Puts {@code element} on its own line before the tag at {@code offset}, at the indent of the project's children. */
    private void insertBefore(int offset, String element, El project) {
        String projectIndent = lineIndent(project.innerEnd());
        String child = prefixAll(element, projectIndent + indentUnit());
        int lineStart = lineStart(offset);
        if (text.substring(lineStart, offset).isBlank()) {
            text = text.substring(0, lineStart) + child + newline + text.substring(lineStart);
        } else {
            text = text.substring(0, offset) + newline + child + newline + projectIndent + text.substring(offset);
        }
    }

    private int lineStart(int offset) {
        int i = offset;
        while (i > 0 && text.charAt(i - 1) != '\n') {
            i--;
        }
        return i;
    }

    private String lineIndent(int offset) {
        int i = lineStart(offset);
        int j = i;
        while (j < text.length() && (text.charAt(j) == ' ' || text.charAt(j) == '\t')) {
            j++;
        }
        return text.substring(i, j);
    }
}
