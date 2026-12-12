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
