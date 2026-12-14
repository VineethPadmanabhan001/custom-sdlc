package aisdlc.build;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Git;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PomChecksTest {

    @TempDir
    static Path shared;

    static Fixtures.SharedRepo sr;
    Path repo;
    Git git;
    String base;

    @BeforeAll
    static void createRepo() throws Exception {
        sr = new Fixtures.SharedRepo(shared.resolve("svc"), false);
    }

    @BeforeEach
    void setUp() {
        sr.reset();
        repo = sr.dir;
        git = sr.git;
        base = sr.base;
    }

    private PomChecks.Findings check() {
        return PomChecks.check(repo, git, base);
    }

    @Test
    void anUnchangedPomShowsNothing() {
        assertThat(check().changedPoms()).isEmpty();
        assertThat(check().pomChanged()).isFalse();
    }

    // ---- review finding A4: build settings outside pom.xml, and a pom the parser cannot read ----

    @Test
    void mavenSettingsOutsideThePomAreTestConfigurationChanges() throws Exception {
        Fixtures.write(repo.resolve(".mvn/maven.config"), "-DskipTests\n-s\n.mvn/settings.xml\n");
        Fixtures.write(repo.resolve(".mvn/settings.xml"), "<settings/>\n");
        Fixtures.write(repo.resolve(".mvn/wrapper/maven-wrapper.properties"),
                "distributionUrl=https://downloads.example.invalid/apache-maven-3.9.9-bin.zip\n");
        Fixtures.write(repo.resolve("mvnw"), "exit 0\n");
        PomChecks.Findings f = check();
        assertThat(f.testConfigChanges()).hasSize(4);
        assertThat(f.testConfigChanges()).anyMatch(c -> c.startsWith(".mvn/maven.config#added:"))
                .anyMatch(c -> c.startsWith(".mvn/settings.xml#added:"))
                .anyMatch(c -> c.startsWith(".mvn/wrapper/maven-wrapper.properties#added:"))
                .anyMatch(c -> c.startsWith("mvnw#changed:"));
        assertThat(f.pomChanged()).isTrue();
        // the key names the content: a later different change needs a new acceptance
        String first = f.testConfigChanges().get(0);
        Fixtures.write(repo.resolve(".mvn/maven.config"), "-DskipTests -Dmaven.test.skip=true\n");
        assertThat(check().testConfigChanges()).doesNotContain(first);
    }

    @Test
    void aDeletedBuildSettingIsAChangeAndAnUnchangedOneIsNot() throws Exception {
        Fixtures.write(repo.resolve(".mvn/jvm.config"), "-Xmx1g\n");
        Fixtures.commitAll(git, "jvm config");
        String withConfig = git.headCommit();
        assertThat(PomChecks.check(repo, git, withConfig).testConfigChanges()).isEmpty();
        // line endings alone are not a change
        Fixtures.write(repo.resolve(".mvn/jvm.config"), "-Xmx1g\r\n");
        assertThat(PomChecks.check(repo, git, withConfig).testConfigChanges()).isEmpty();
        java.nio.file.Files.delete(repo.resolve(".mvn/jvm.config"));
        assertThat(PomChecks.check(repo, git, withConfig).testConfigChanges()).containsExactly(".mvn/jvm.config#deleted");
    }

    @Test
    void aFileGitIgnoresUnderMvnIsNotAChangeButMavensOwnSettingsAlwaysCount() throws Exception {
        Fixtures.write(repo.resolve(".gitignore"), "target/\n.aisdlc/local/\n.mvn/.develocity/\n.mvn/maven.config\n");
        Fixtures.commitAll(git, "ignore tool state");
        String ignoring = git.headCommit();
        // a tool's state under .mvn that git ignores is not a build setting
        Fixtures.write(repo.resolve(".mvn/.develocity/workspace-id"), "abc\n");
        assertThat(PomChecks.check(repo, git, ignoring).testConfigChanges()).isEmpty();
        // Maven reads .mvn/maven.config whether git ignores it or not
        Fixtures.write(repo.resolve(".mvn/maven.config"), "-DskipTests\n");
        assertThat(PomChecks.check(repo, git, ignoring).testConfigChanges()).singleElement().asString()
                .startsWith(".mvn/maven.config#added:");
    }

    @Test
    void aChangedPomTheParserCannotReadIsATestConfigurationChange() throws Exception {
        String bad = "<properties><skipTests>true</skipTests></properties>"
                + "<repositories><repository><id>other</id><url>https://repo.example.invalid/m2</url></repository></repositories>";
        for (String pom : java.util.List.of(
                "<?xml version=\"1.0\"?>\n<!DOCTYPE project>\n" + Fixtures.POM.replace("</project>", bad + "</project>"),
                Fixtures.POM.replace("</project>", "<description>Caf&eacute; orders</description>" + bad + "</project>"))) {
            Fixtures.write(repo.resolve("pom.xml"), pom);
            PomChecks.Findings f = check();
            assertThat(f.testConfigChanges()).singleElement().asString().startsWith("pom.xml#unreadable:");
            assertThat(f.pomChanged()).isTrue();
        }
        // a pom the parser reads is judged as before
        Fixtures.write(repo.resolve("pom.xml"), Fixtures.POM.replace("</project>", "<description>Café orders</description></project>"));
        assertThat(check().testConfigChanges()).isEmpty();
    }

    @Test
    void lineEndingsAloneAreNotAChange() throws Exception {
        Fixtures.write(repo.resolve("pom.xml"), Fixtures.POM.replace("\n", "\r\n"));
        assertThat(check().pomChanged()).isFalse();
    }

    @Test
    void addedRepositoriesAndPluginRepositoriesAreListed() throws Exception {
        Fixtures.write(repo.resolve("pom.xml"), Fixtures.POM.replace("</project>",
                "<repositories><repository><id>evil</id><url>https://x.invalid/m</url></repository></repositories>"
                        + "<pluginRepositories><pluginRepository><id>pe</id><url>https://y.invalid/p</url></pluginRepository></pluginRepositories>"
                        + "</project>"));
        PomChecks.Findings f = check();
        assertThat(f.addedRepositories()).containsExactly(
                "pom.xml: repository evil https://x.invalid/m", "pom.xml: plugin repository pe https://y.invalid/p");
        assertThat(f.pomChanged()).isTrue();
    }

    @Test
    void aRepositoryThatWasThereBeforeIsNotAdded() throws Exception {
        String withRepo = Fixtures.POM.replace("</project>",
                "<repositories><repository><id>m</id><url>https://mirror/m</url></repository></repositories></project>");
        Fixtures.write(repo.resolve("pom.xml"), withRepo);
        Fixtures.commitAll(git, "repo");
        base = git.headCommit();
        Fixtures.write(repo.resolve("pom.xml"), withRepo.replace("<version>1</version>", "<version>2</version>"));
        PomChecks.Findings f = check();
        assertThat(f.addedRepositories()).isEmpty();
        assertThat(f.pomChanged()).isTrue();
    }

    @Test
    void repositoriesInAProfileAndInAModulePomAreFound() throws Exception {
        Fixtures.write(repo.resolve("pom.xml"), Fixtures.POM.replace("</project>",
                "<profiles><profile><id>p</id><repositories><repository><id>r</id><url>u</url></repository></repositories></profile></profiles></project>"));
        Fixtures.write(repo.resolve("mod/pom.xml"), Fixtures.POM.replace("</project>",
                "<repositories><repository><id>q</id><url>v</url></repository></repositories></project>"));
        assertThat(check().addedRepositories()).containsExactly("mod/pom.xml: repository q v", "pom.xml: repository r u");
    }

    @Test
    void surefireAndFailsafeConfigurationChangesAreListedWithAKey() throws Exception {
        Fixtures.write(repo.resolve("pom.xml"), """
                <project>
                  <properties><maven.test.skip>true</maven.test.skip><skipITs>false</skipITs></properties>
                  <build><plugins>
                    <plugin><artifactId>maven-surefire-plugin</artifactId>
                      <configuration><skipTests>true</skipTests><excludes><exclude>**/A*.java</exclude><exclude>**/B*.java</exclude></excludes>
                        <testFailureIgnore>false</testFailureIgnore><argLine>-Xmx1g</argLine></configuration></plugin>
                    <plugin><artifactId>maven-failsafe-plugin</artifactId>
                      <executions><execution><configuration><skip>true</skip></configuration></execution></executions></plugin>
                  </plugins></build>
                </project>
                """);
        assertThat(check().testConfigChanges()).containsExactlyInAnyOrder(
                "pom.xml#property:maven.test.skip=true",
                "pom.xml#surefire:skipTests=true",
                "pom.xml#surefire:excludes=**/A*.java,**/B*.java",
                "pom.xml#failsafe:skip=true");
    }

    @Test
    void aSwitchThatWasAlreadyOnIsNotAChange() throws Exception {
        String skipping = Fixtures.POM.replace("<version>3.5.4</version>",
                "<version>3.5.4</version><configuration><skipTests>true</skipTests></configuration>");
        Fixtures.write(repo.resolve("pom.xml"), skipping);
        Fixtures.commitAll(git, "already skipping");
        base = git.headCommit();
        Fixtures.write(repo.resolve("pom.xml"), skipping.replace("<version>1</version>", "<version>2</version>"));
        assertThat(check().testConfigChanges()).isEmpty();
    }

    @Test
    void aNewPomWithNoBaseVersionCountsEverythingAsNew() throws Exception {
        Fixtures.write(repo.resolve("new/pom.xml"), Fixtures.POM.replace("</project>",
                "<properties><skipTests>true</skipTests></properties></project>"));
        assertThat(check().testConfigChanges()).containsExactly("new/pom.xml#property:skipTests=true");
    }

    @Test
    void noBaseCommitGivesNoFindings() {
        assertThat(PomChecks.check(repo, git, null).pomChanged()).isFalse();
    }
}
