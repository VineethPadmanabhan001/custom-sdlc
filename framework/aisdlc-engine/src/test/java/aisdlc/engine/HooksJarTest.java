package aisdlc.engine;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.TextFiles;
import aisdlc.core.UserHome;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A repo's hooks name the stable jar, so they follow {@code aisdlc update} (O-11), from the terminal as from the UI. */
class HooksJarTest {

    @TempDir
    Path tmp;

    @Test
    void theHooksNameTheStableCopyAndNotTheVersionThatRuns() {
        UserHome home = UserHome.of(tmp);
        Path version = tmp.resolve("0.1.0/bin/aisdlc.jar");
        TextFiles.write(version, "jar");
        assertThat(Engine.hooksJar(home, version)).as("no stable copy: the jar that runs").isEqualTo(version);
        TextFiles.write(home.stableJar(), "jar");
        assertThat(Engine.hooksJar(home, version)).isEqualTo(home.stableJar());
        assertThat(Engine.hooksJar(home, null)).as("from a folder of classes: no hook can name a jar").isNull();
        assertThat(Engine.hooksJar(null, version)).isEqualTo(version);
    }
}
