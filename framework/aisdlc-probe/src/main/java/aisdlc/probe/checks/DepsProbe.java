package aisdlc.probe.checks;

import aisdlc.core.Git;
import aisdlc.core.ProcessRunner;
import aisdlc.deps.Coords;
import aisdlc.deps.DependencyTree;
import aisdlc.deps.DepsMap;
import aisdlc.deps.Maven;
import aisdlc.deps.Pom;
import aisdlc.probe.Mode;
import aisdlc.probe.Outcome;
import aisdlc.probe.ProbeContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Check 19 (DD-29, DD-25; slice 2 spec 9.5): which path of the dependency map works here. With
 * {@code deps.internalGroups} and a service POM (the repo the probe runs in), through the same Maven calls the map makes:
 * <ol>
 *   <li>(a) the mirror serves one internal POM: {@code dependency:get} of the service's parent POM when it is internal,
 *       else of the first internal artifact of the service's dependency tree;</li>
 *   <li>(b) a sources jar exists for an internal library ({@code dependency:get ...:jar:sources}, up to
 *       {@value #LIBRARIES_TRIED} libraries of the tree);</li>
 *   <li>(c) {@code javap} is in the JDK that {@code mvn -v} names, and runs.</li>
 * </ol>
 * It picks {@code deps.api: sources} when (a) and (b) pass, {@code signatures} when (a) and (c) pass without (b), and
 * nothing (a fail) when (a) fails or neither path works. Without {@code deps.internalGroups}, or outside a service
 * repo, it is skipped and changes nothing. The evidence holds counts and fixed phrases only: never a coordinate (an
 * internal group often names the company), a host or a user name.
 */
final class DepsProbe extends BaseProbe {

    static final int LIBRARIES_TRIED = 3;

    DepsProbe() {
        super("19", "Internal artifacts on the mirror: an internal POM, a sources jar, javap (the dependency map)", Mode.AUTO, "deps.api");
    }

    @Override
    public String waitNote() {
        return "Maven resolves the service's dependency tree and fetches an internal POM and a sources jar through the mirror;"
                + " this can take a few minutes";
    }

    @Override
    public Outcome run(ProbeContext ctx) {
        List<String> groups = DepsMap.Settings.of(ctx.config()).internalGroups();
        if (groups.isEmpty()) {
            return Outcome.skipped("not configured: deps.internalGroups is empty, so there is no internal artifact to look for;"
                    + " nothing was changed");
        }
        Path repo = Git.findRepoRoot(ctx.env().workDir());
        if (repo == null || !Files.isRegularFile(repo.resolve("pom.xml"))) {
            return Outcome.skipped("no service POM: run doctor --probe in a Maven service's repo (the folder with its pom.xml);"
                    + " nothing was changed");
        }
        String path = ctx.env().env().apply("PATH");
        if (path == null) {
            path = ctx.env().env().apply("Path");
        }
        Maven maven = new Maven(repo, ctx.runner(), Maven.mvnw(repo, path), Maven.localRepositories(repo),
                ctx.config().getString("build.javaHome", ""));

        // Maven itself, and (c) javap in the JDK it runs on
        Maven.Jdk jdk = maven.jdk();
        if (!jdk.mavenRan()) {
            return Outcome.fail("Maven did not answer `mvn -v` in the service's repo, so the mirror was not checked; deps.api is"
                    + " left as it is. Check the repo's Maven wrapper, or that mvn is on the PATH.");
        }
        String java = jdk.javaVersion() == null ? "" : " (Java " + jdk.javaVersion() + ")";
        boolean javap = false;
        String javapText;
        if (jdk.javap() == null) {
            javapText = "the JDK Maven runs on" + java + " has no javap";
        } else {
            ProcessRunner.Result r = ctx.runner().run(ctx.quick(List.of(jdk.javap().toString(), "-version"), ctx.runDir()));
            javap = r.ok();
            javapText = javap ? "javap is in the JDK Maven runs on" + java : "the javap of the JDK Maven runs on" + java + " did not run";
        }

        // the service's POM and its tree
        Pom service;
        try {
            service = Pom.read(repo.resolve("pom.xml"));
        } catch (IllegalArgumentException e) {
            return Outcome.fail("the service's pom.xml cannot be read (" + e.getMessage() + "); deps.api is left as it is");
        }
        DependencyTree.Tree tree = DependencyTree.run(maven, ctx.scratch("check19"));
        Set<String> modules = new HashSet<>();
        tree.modules().forEach(m -> modules.add(m.groupId() + ":" + m.artifactId()));
        List<DependencyTree.Node> internal = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (DependencyTree.Node n : tree.nodes()) {
            if (Coords.internal(n.groupId(), groups) && !modules.contains(n.groupId() + ":" + n.artifactId()) && n.coords().plain()
                    && seen.add(n.coords().toString())) {
                internal.add(n);
            }
        }
        String treeText = tree.ok() ? "the dependency tree has " + internal.size() + " internal artifact" + (internal.size() == 1 ? "" : "s")
                : "Maven could not resolve the service's dependency tree (" + exitOf(tree.failure()) + ")";

        // (a) one internal POM through the mirror
        Coords pom = null;
        String pomWhat = null;
        Coords parent = service.parent();
        if (parent != null && Coords.internal(parent.groupId(), groups)) {
            String v = Pom.resolve(parent.version(), List.of(service.properties(), Map.of()));
            Coords c = new Coords(parent.groupId(), parent.artifactId(), v);
            if (c.plain()) {
                pom = c;
                pomWhat = "the service's parent POM";
            }
        }
        if (pom == null && !internal.isEmpty()) {
            pom = internal.get(0).coords();
            pomWhat = "the POM of the first internal artifact of the tree";
        }
        if (pom == null) {
            return Outcome.fail("no internal POM to ask for: the service's parent is not under deps.internalGroups and " + treeText
                    + ". Check the prefixes in deps.internalGroups; deps.api is left as it is.");
        }
        ProcessRunner.Result a = maven.get(pom, null, "pom", repo);
        if (!a.ok()) {
            return Outcome.fail("the mirror did not serve " + pomWhat + " through Maven (" + how(a) + "); " + treeText + "; " + javapText
                    + ". deps.api is left as it is: the map will list what it cannot fetch. Ask for the internal repositories on"
                    + " the mirror, or check deps.internalGroups.");
        }
        if (!tree.ok()) {
            return Outcome.fail("the mirror serves " + pomWhat + ", but " + treeText + ", so no library was tried for sources; "
                    + javapText + ". deps.api is left as it is; the map cannot be built until the tree resolves.");
        }

        // (b) a sources jar for an internal library
        List<DependencyTree.Node> libraries = internal.stream()
                .filter(n -> n.classifier() == null && ("jar".equals(n.type()) || "bundle".equals(n.type()))).limit(LIBRARIES_TRIED).toList();
        if (libraries.isEmpty()) {
            return Outcome.pass("the mirror serves " + pomWhat + "; " + treeText + " but no internal library, so no sources jar was"
                    + " tried; " + javapText + ". deps.api is left as it is (auto tries the sources, then the signatures).");
        }
        int withSources = 0;
        for (DependencyTree.Node lib : libraries) {
            ProcessRunner.Result b = maven.get(lib.coords(), "sources", "jar", repo);
            if (b.ok()) {
                withSources++;
                break;
            }
            if (b.notStarted() || b.timedOut()) {
                break;
            }
        }
        String tried = libraries.size() == 1 ? "the 1 internal library tried" : "the " + libraries.size() + " internal libraries tried";
        if (withSources > 0) {
            return Outcome.pass("the mirror serves " + pomWhat + " and a sources jar of an internal library; " + javapText
                    + (javap ? "" : " (a library without sources will list no API)") + ". The map reads sources.",
                    Outcome.setting("deps.api", "sources"));
        }
        if (javap) {
            return Outcome.pass("the mirror serves " + pomWhat + " but no sources jar for " + tried + "; " + javapText
                    + ". The map lists the signatures of the binary jars.", Outcome.setting("deps.api", "signatures"));
        }
        return Outcome.fail("the mirror serves " + pomWhat + " but no sources jar for " + tried + ", and " + javapText
                + ": neither path of the map works, so it will list no API. deps.api is left as it is. Set build.javaHome to a"
                + " JDK (not a JRE), or ask for the sources jars on the mirror.");
    }

    /** How a Maven run failed, without its output (which names hosts). */
    private static String how(ProcessRunner.Result r) {
        if (r.notStarted()) {
            return "Maven could not be started";
        }
        if (r.timedOut()) {
            return "it did not finish in time";
        }
        return "exit " + r.exitCode();
    }

    /** "exit 1" from a tree failure, or a fixed phrase: the failure text holds Maven's error line, which may name a host. */
    private static String exitOf(String failure) {
        if (failure == null) {
            return "no reason given";
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("exit (-?\\d+)").matcher(failure);
        if (m.find()) {
            return "exit " + m.group(1);
        }
        return failure.contains("in time") ? "it did not finish in time" : failure.contains("started") ? "Maven could not be started"
                : "no tree was written";
    }
}
