package aisdlc.contract;

import aisdlc.core.AisdlcException;
import aisdlc.core.Clock;
import aisdlc.core.Config;
import aisdlc.core.Locations;
import aisdlc.core.Paths;
import aisdlc.core.Templates;
import aisdlc.core.TextFiles;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * {@code aisdlc contract setup} (section 10.5, O-7): generates the contract-test setup into the service from
 * {@code templates/contract-test/} (through {@link Templates}, so a team or a repo can override a file by name, O-38):
 * the validator dependency in the module's {@code pom.xml}, {@code ContractTestBase}, {@code ContractCallRecorder} and
 * {@code src/test/resources/aisdlc-contract.properties}. Existing Java files are kept (they may have been edited); the
 * properties file always follows the mode and the effective contract's path. With {@code contract.tests: off} nothing is
 * generated; a service that has the setup already gets the mode.
 */
public final class ContractSetup {

    public static final String PROPERTIES_NAME = "aisdlc-contract.properties";
    private static final String TEMPLATE_DIR = "contract-test/";
    private static final Set<String> SKIP_DIRS = Set.of("target", ".git", "node_modules", ".aisdlc", "build", ".idea", ".mvn");
    private static final Pattern PACKAGE = Pattern.compile("(?m)^\\s*package\\s+([\\w.]+)\\s*;");
    private static final Pattern MODE_LINE = Pattern.compile("(?m)^contract\\.mode=.*$");
    private static final Pattern BOOT_APP = Pattern.compile("(?m)^\\s*@SpringBootApplication\\b");

    private final Paths paths;
    private final Clock clock;
    private final Config config;
    private final Templates templates;

    public ContractSetup(Path repoRoot) {
        this(repoRoot, Clock.system(), null, null);
    }

    /** {@code config} and {@code locations} may be null: they come from the repo and the environment. */
    public ContractSetup(Path repoRoot, Clock clock, Config config, Locations locations) {
        this.paths = new Paths(repoRoot);
        this.clock = clock;
        this.config = config != null ? config : Config.load(repoRoot);
        this.templates = locations != null ? new Templates(repoRoot, locations) : Templates.of(repoRoot);
    }

    /** A generated file and what happened to it: {@code created}, {@code updated}, {@code unchanged} or {@code kept}. */
    public record FileAction(String path, String action) {
    }

    public record Result(String module, String testPackage, String mode, String contractFile, boolean dependencyAdded,
                         boolean propertyAdded, List<FileAction> files, List<String> notes) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("module", module);
            m.put("package", testPackage);
            m.put("mode", mode);
            m.put("contractFile", contractFile);
            m.put("dependencyAdded", dependencyAdded);
            m.put("propertyAdded", propertyAdded);
            m.put("files", files);
            m.put("notes", notes);
            return m;
        }
    }

    /** True when any module has {@code src/test/resources/aisdlc-contract.properties}. */
    public static boolean isPresent(Path repoRoot) {
        return propertiesFile(repoRoot) != null;
    }

    /** The first module's {@code src/test/resources/aisdlc-contract.properties}, or null. */
    private static Path propertiesFile(Path repoRoot) {
        Path[] found = {null};
        try {
            Files.walkFileTree(repoRoot, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    return !dir.equals(repoRoot) && SKIP_DIRS.contains(dir.getFileName().toString())
                            ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (file.getFileName().toString().equals(PROPERTIES_NAME) && file.getParent() != null
                            && file.getParent().endsWith(java.nio.file.Path.of("src", "test", "resources"))) {
                        found[0] = file;
                        return FileVisitResult.TERMINATE;
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            return null;
        }
        return found[0];
    }

    /**
     * {@code contract.tests: off} in a service that has the setup: only the mode in its properties file changes. A base class
     * from before {@code off} was known would take it for {@code on}, so such a service gets {@code report}: the violations
     * are recorded and fail nothing.
     */
    private Result switchOff(Path module) {
        Path props = module == null ? propertiesFile(paths.root())
                : resolveModule(module).resolve("src/test/resources").resolve(PROPERTIES_NAME);
        if (props == null || !Files.isRegularFile(props)) {
            throw AisdlcException.refused("contract.tests is off: no contract-test setup is generated (DD-22)");
        }
        Path moduleDir = props.getParent().getParent().getParent().getParent();
        boolean known = baseClassKnowsOff(moduleDir.resolve("src/test/java"));
        String mode = known ? "off" : "report";
        String text = TextFiles.normalizeNewlines(TextFiles.read(props));
        String next = MODE_LINE.matcher(text).find() ? MODE_LINE.matcher(text).replaceFirst("contract.mode=" + mode)
                : text + (text.endsWith("\n") || text.isEmpty() ? "" : "\n") + "contract.mode=" + mode + "\n";
        Matcher file = Pattern.compile("(?m)^contract\\.file=(.*)$").matcher(text);
        List<String> notes = known ? List.of() : List.of("this service's ContractTestBase is older and does not know 'off', so its "
                + "mode is now 'report': violations are recorded and fail no test. To get the new class, delete ContractTestBase.java "
                + "while contract.tests is on, and run aisdlc contract setup");
        return new Result(paths.rel(moduleDir), null, mode, file.find() ? file.group(1).strip() : null, false, false,
                List.of(new FileAction(paths.rel(props), writeIfChanged(props, next))), notes);
    }

    private static boolean baseClassKnowsOff(Path testJava) {
        if (!Files.isDirectory(testJava)) {
            return false;
        }
        try (java.util.stream.Stream<Path> s = Files.walk(testJava)) {
            return s.filter(p -> p.getFileName().toString().equals("ContractTestBase.java"))
                    .anyMatch(p -> TextFiles.read(p).contains("\"off\".equalsIgnoreCase"));
        } catch (IOException e) {
            return false;
        }
    }

    /** Generates the setup. {@code module} may be null: the one module with a {@code @SpringBootApplication} class. */
    public Result generate(Path module) {
        EffectiveContract effective = new EffectiveContract(paths.root(), clock, config);
        String mode = effective.mode();
        if (mode.equals("off")) {
            return switchOff(module);
        }
        PinFile pin = PinFile.read(paths.pinFile());
        if (pin == null) {
            throw AisdlcException.usage("no pinned contract; run: aisdlc contract pin <path-to-yaml-or-json>");
        }
        Path moduleDir = module != null ? resolveModule(module) : findModule();
        Path pom = moduleDir.resolve("pom.xml");
        if (!Files.isRegularFile(pom)) {
            throw AisdlcException.usage("no pom.xml in " + paths.rel(moduleDir) + "; contract setup supports Maven services");
        }
        List<String> notes = new ArrayList<>();
        String testPackage = testPackage(moduleDir);
        EffectiveContract.Result eff = effective.write(null);

        // pom.xml
        PomEditor editor = new PomEditor(TextFiles.read(pom));
        String version = config.getString("contract.validatorVersion", "2.44.9");
        PomEditor.Change change = editor.addValidator(version);
        if (change.any()) {
            try {
                Files.write(pom, editor.text().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            } catch (IOException e) {
                throw AisdlcException.internal("cannot write " + pom + ": " + e.getMessage(), e);
            }
        }

        Map<String, String> values = new LinkedHashMap<>();
        values.put("version", toolVersion());
        values.put("package", testPackage);
        values.put("mode", mode);
        values.put("file", relative(moduleDir, paths.effectiveContract(pin.name())));

        List<FileAction> files = new ArrayList<>();
        Path javaDir = moduleDir.resolve("src/test/java").resolve(testPackage.replace('.', '/'));
        for (String name : List.of("ContractTestBase.java", "ContractCallRecorder.java")) {
            Path target = javaDir.resolve(name);
            String text = templates.render(TEMPLATE_DIR + name + ".tpl", values);
            files.add(new FileAction(paths.rel(target), writeJava(target, text)));
        }
        Path props = moduleDir.resolve("src/test/resources").resolve(PROPERTIES_NAME);
        files.add(new FileAction(paths.rel(props), writeIfChanged(props, templates.render(TEMPLATE_DIR + PROPERTIES_NAME + ".tpl", values))));
        if (!eff.written()) {
            notes.add("the effective contract was not written");
        }
        return new Result(paths.rel(moduleDir), testPackage, mode, values.get("file"), change.dependencyAdded(),
                change.propertyAdded(), files, notes);
    }

    // ---- the module and its package ----

    private Path resolveModule(Path module) {
        Path dir = module.isAbsolute() ? module : paths.root().resolve(module);
        dir = dir.normalize();
        if (!Files.isDirectory(dir)) {
            throw AisdlcException.usage("the module folder " + module + " does not exist");
        }
        return dir;
    }

    private Path findModule() {
        Set<Path> modules = new LinkedHashSet<>();
        for (Path app : bootApplications(paths.root())) {
            modules.add(moduleOf(app));
        }
        if (modules.isEmpty()) {
            throw AisdlcException.usage("no class with @SpringBootApplication found; name the service's folder with --module "
                    + "and set contract.testPackage");
        }
        if (modules.size() > 1) {
            List<String> names = new ArrayList<>();
            modules.forEach(m -> names.add(paths.rel(m)));
            throw AisdlcException.usage("several modules have a @SpringBootApplication class (" + String.join(", ", names)
                    + "); name one with --module");
        }
        return modules.iterator().next();
    }

    private static Path moduleOf(Path appFile) {
        Path p = appFile;
        while (p != null && !(p.getFileName() != null && p.getFileName().toString().equals("src"))) {
            p = p.getParent();
        }
        return p == null ? appFile.getParent() : p.getParent();
    }

    private static List<Path> bootApplications(Path root) {
        List<Path> out = new ArrayList<>();
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    return !dir.equals(root) && SKIP_DIRS.contains(dir.getFileName().toString())
                            ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    String n = file.toString().replace('\\', '/');
                    if (n.endsWith(".java") && n.contains("/src/main/java/") && attrs.size() < 1_000_000
                            && BOOT_APP.matcher(TextFiles.read(file)).find()) {
                        out.add(file);
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            throw AisdlcException.internal("cannot search " + root + ": " + e.getMessage(), e);
        }
        return out;
    }

    private String testPackage(Path moduleDir) {
        String configured = config.getString("contract.testPackage", "");
        if (configured != null && !configured.isBlank()) {
            return configured.strip();
        }
        List<Path> apps = bootApplications(moduleDir);
        if (apps.isEmpty()) {
            throw AisdlcException.usage("no class with @SpringBootApplication in " + paths.rel(moduleDir)
                    + "; set contract.testPackage in .aisdlc/config.yaml");
        }
        Matcher m = PACKAGE.matcher(TextFiles.read(apps.get(0)));
        String base = m.find() ? m.group(1) : "";
        return base.isEmpty() ? "contract" : base + ".contract";
    }

    // ---- files ----

    private String writeJava(Path target, String text) {
        if (Files.exists(target)) {
            return same(target, text) ? "unchanged" : "kept";
        }
        TextFiles.write(target, text);
        return "created";
    }

    private String writeIfChanged(Path target, String text) {
        if (Files.exists(target)) {
            if (same(target, text)) {
                return "unchanged";
            }
            TextFiles.write(target, text);
            return "updated";
        }
        TextFiles.write(target, text);
        return "created";
    }

    private static boolean same(Path file, String text) {
        return TextFiles.normalizeNewlines(TextFiles.read(file)).equals(TextFiles.normalizeNewlines(text));
    }

    private static String relative(Path moduleDir, Path file) {
        return moduleDir.toAbsolutePath().normalize().relativize(file.toAbsolutePath().normalize()).toString().replace('\\', '/');
    }

    private static String toolVersion() {
        String v = ContractSetup.class.getPackage().getImplementationVersion();
        return v == null || v.isBlank() ? "dev" : v;
    }
}
