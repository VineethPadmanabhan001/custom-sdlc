package aisdlc.build;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/**
 * Reads the Surefire and Failsafe reports ({@code **}{@code /target/surefire-reports/TEST-*.xml} and
 * {@code failsafe-reports}) with StAX (spec 9.4). A test's ID is {@code classname#name}, with a trailing {@code ()} of
 * a JUnit 5 name dropped so it matches the selector form {@code Class#method}.
 */
public final class SurefireReports {

    private static final Set<String> SKIP_DIRS = Set.of(".git", "node_modules", ".aisdlc", ".idea", ".vscode");

    /** One test case of a report. {@code status} is a {@link TestRunResult} status constant. */
    public record Case(String id, String status, String message) {
    }

    /** Everything the reports hold. {@code files} is how many report files were read. */
    public record Report(List<Case> cases, int files) {

        public int run() {
            return cases.size();
        }

        public long count(String status) {
            return cases.stream().filter(c -> c.status().equals(status)).count();
        }

        public List<Case> withStatus(String status) {
            return cases.stream().filter(c -> c.status().equals(status)).toList();
        }

        /** The failed and errored tests, in report order. */
        public List<Case> failing() {
            return cases.stream().filter(c -> c.status().equals(TestRunResult.FAILED) || c.status().equals(TestRunResult.ERROR)).toList();
        }
    }

    private SurefireReports() {
    }

    /**
     * Reads every report under {@code root}. Reports last written before {@code notBefore} (when given) are ignored: they
     * belong to an earlier run.
     */
    public static Report read(Path root, Instant notBefore) {
        List<Path> files = new ArrayList<>();
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    return !dir.equals(root) && SKIP_DIRS.contains(dir.getFileName().toString())
                            ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    String name = file.getFileName().toString();
                    Path parent = file.getParent();
                    String folder = parent == null || parent.getFileName() == null ? "" : parent.getFileName().toString();
                    if (name.startsWith("TEST-") && name.endsWith(".xml")
                            && (folder.equals("surefire-reports") || folder.equals("failsafe-reports"))
                            && (notBefore == null || !attrs.lastModifiedTime().toInstant().isBefore(notBefore))) {
                        files.add(file);
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            // an unreadable tree gives what was found so far
        }
        files.sort(null);
        List<Case> cases = new ArrayList<>();
        int read = 0;
        for (Path f : files) {
            if (parse(f, cases)) {
                read++;
            }
        }
        return new Report(cases, read);
    }

    /** The test ID: {@code classname#name}. */
    public static String testId(String classname, String name) {
        String n = name == null ? "" : name.replaceFirst("\\(\\)$", "");
        return classname == null || classname.isBlank() ? n : classname + "#" + n;
    }

    private static boolean parse(Path file, List<Case> out) {
        XMLInputFactory f = XMLInputFactory.newFactory();
        f.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        try (InputStream in = Files.newInputStream(file)) {
            XMLStreamReader r = f.createXMLStreamReader(in);
            String id = null;
            String status = null;
            String message = null;
            StringBuilder text = null;
            while (r.hasNext()) {
                int ev = r.next();
                if (ev == XMLStreamConstants.START_ELEMENT) {
                    String el = r.getLocalName();
                    switch (el) {
                        case "testcase" -> {
                            id = testId(r.getAttributeValue(null, "classname"), r.getAttributeValue(null, "name"));
                            status = TestRunResult.PASSED;
                            message = null;
                        }
                        case "failure", "error", "skipped" -> {
                            if (id != null && status.equals(TestRunResult.PASSED)) {
                                status = el.equals("failure") ? TestRunResult.FAILED
                                        : el.equals("error") ? TestRunResult.ERROR : TestRunResult.SKIPPED;
                                message = r.getAttributeValue(null, "message");
                                text = new StringBuilder();
                            }
                        }
                        default -> {
                        }
                    }
                } else if (ev == XMLStreamConstants.CHARACTERS || ev == XMLStreamConstants.CDATA) {
                    if (text != null && text.length() < 2000) {
                        text.append(r.getText());
                    }
                } else if (ev == XMLStreamConstants.END_ELEMENT) {
                    String el = r.getLocalName();
                    if (el.equals("failure") || el.equals("error") || el.equals("skipped")) {
                        if ((message == null || message.isBlank()) && text != null) {
                            message = text.toString();
                        }
                        text = null;
                    } else if (el.equals("testcase") && id != null) {
                        out.add(new Case(id, status, firstLine(message)));
                        id = null;
                    }
                }
            }
            r.close();
            return true;
        } catch (IOException | XMLStreamException e) {
            return false;
        }
    }

    /** The first non-blank line of a message, cut at 200 characters; null when there is none. */
    static String firstLine(String message) {
        if (message == null) {
            return null;
        }
        for (String l : message.split("\r?\n")) {
            String t = l.strip();
            if (!t.isEmpty()) {
                return t.length() > 200 ? t.substring(0, 200) : t;
            }
        }
        return null;
    }
}
