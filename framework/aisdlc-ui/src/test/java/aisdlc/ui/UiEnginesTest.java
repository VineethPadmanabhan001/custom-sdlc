package aisdlc.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.InstallInfo;
import aisdlc.engine.Engine;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Section 9.3, O-75: each repo's engine names the stable aisdlc.jar of install.json, never the UI jar. */
class UiEnginesTest {

    private final TestUi.Fixture fixture = TestUi.Fixture.create();
    private final UiEngines engines = new UiEngines(fixture.context());

    @AfterEach
    void cleanUp() {
        fixture.close();
    }

    private Path install() throws Exception {
        Path jar = Files.createDirectories(fixture.home.binDir()).resolve("aisdlc.jar");
        Files.writeString(jar, "jar");
        InstallInfo info = new InstallInfo();
        info.version = "1.0.0";
        info.jar = jar.toString();
        info.write(fixture.home.installJson());
        return jar;
    }

    @Test
    void theEngineNamesTheStableJarOfInstallJson() throws Exception {
        Path jar = install();
        Path repo = Files.createDirectories(fixture.dir.resolve("repo"));
        Engine e = engines.forRepo(repo);
        assertThat(e.jar()).isEqualTo(jar);
        assertThat(e.root()).isEqualTo(repo.toAbsolutePath().normalize());
        assertThat(e.userHome().root()).isEqualTo(fixture.home.root());
        assertThat(e.clock()).isSameAs(fixture.clock);
        assertThat(engines.requireStableJar()).isEqualTo(jar);
    }

    @Test
    void withoutInstallJsonTheEngineHasNoJarAndStartIsRefused() throws Exception {
        Path repo = Files.createDirectories(fixture.dir.resolve("repo"));
        assertThat(engines.forRepo(repo).jar()).isNull();
        assertThatThrownBy(engines::requireStableJar).isInstanceOf(AisdlcException.class)
                .hasMessageContaining("run `aisdlc setup`")
                .satisfies(e -> assertThat(((AisdlcException) e).exitCode()).isEqualTo(AisdlcException.REFUSED));
    }

    @Test
    void aMissingStableJarIsRefusedToo() throws Exception {
        Path jar = install();
        Files.delete(jar);
        assertThatThrownBy(engines::requireStableJar).hasMessageContaining("run `aisdlc setup`");
    }

    @Test
    void oneObjectOfAKindPerRepo() throws Exception {
        Path a = Files.createDirectories(fixture.dir.resolve("a"));
        Path b = Files.createDirectories(fixture.dir.resolve("b"));
        AtomicInteger built = new AtomicInteger();
        StringBuilder first = engines.perRepo(a, StringBuilder.class, e -> {
            built.incrementAndGet();
            return new StringBuilder(e.root().toString());
        });
        assertThat(engines.perRepo(a.resolve(".").normalize(), StringBuilder.class, e -> new StringBuilder()))
                .isSameAs(first);
        assertThat(engines.perRepo(b, StringBuilder.class, e -> new StringBuilder("b"))).isNotSameAs(first);
        assertThat(built).hasValue(1);
    }
}
