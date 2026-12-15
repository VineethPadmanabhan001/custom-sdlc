package aisdlc.docs;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.TextFiles;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Which Maven a repo is asked with: its own wrapper, else the one on the path, by a name the system can start. */
class MavenLocatorTest {

    private static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase().contains("win");

    @TempDir
    Path tmp;

    @Test
    void theWrapperComesFirstAndWithoutOneTheNameCanBeStarted() {
        assertThat(MavenLocator.mvnw(tmp)).isEqualTo(WINDOWS ? "mvn.cmd" : "mvn");
        Path wrapper = tmp.resolve(WINDOWS ? "mvnw.cmd" : "mvnw");
        TextFiles.write(wrapper, "x");
        assertThat(MavenLocator.mvnw(tmp)).isEqualTo(wrapper.toAbsolutePath().toString());
    }
}
