package aisdlc.install;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import aisdlc.core.Json;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** WP24: an install from the real {@code aisdlc-dist/target/dist/}, when WP23's package has been built. */
class RealDistTest {

    private static final Path DIST = Path.of("..", "aisdlc-dist", "target", "dist").toAbsolutePath().normalize();

    private static boolean hasThreeArtefacts() {
        if (!Files.isDirectory(DIST)) {
            return false;
        }
        try (Stream<Path> s = Files.list(DIST)) {
            var names = s.map(p -> p.getFileName().toString()).toList();
            return names.stream().anyMatch(n -> n.startsWith("aisdlc-platform-") && n.endsWith(".zip"))
                    && names.stream().anyMatch(n -> n.startsWith("aisdlc-ui-") && n.endsWith(".jar"))
                    && names.stream().anyMatch(n -> n.matches("aisdlc-[0-9].*\\.jar"));
        } catch (IOException e) {
            return false;
        }
    }

    @Test
    void setupInstallsTheRealPackage(@TempDir Path tmp) throws IOException {
        assumeTrue(hasThreeArtefacts(), "aisdlc-dist/target/dist is not built");
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit("v1.0.0");

        int exit = new SetupService(sb.env()).run(new SetupService.Options("x", kit.url(), DIST, false));

        assertThat(exit).as(sb.said()).isEqualTo(0);
        String version = Json.readTree(sb.userHomeDir.resolve("install.json")).get("version").asText();
        Path home = sb.userHomeDir.resolve(version);
        assertThat(home.resolve("platform.yaml")).isRegularFile();
        assertThat(home.resolve("compatibility.yaml")).isRegularFile();
        assertThat(home.resolve("plugin").resolve("plugin.json")).isRegularFile();
        assertThat(home.resolve("guards").resolve("guard.ps1")).isRegularFile();
        assertThat(home.resolve("bin").resolve("aisdlc.jar")).isRegularFile();
        assertThat(Files.readAllBytes(sb.userHomeDir.resolve("bin").resolve("aisdlc.jar")))
                .isEqualTo(Files.readAllBytes(DIST.resolve("aisdlc-" + version + ".jar")));
        assertThat(Files.readAllBytes(sb.userHomeDir.resolve("bin").resolve("aisdlc-ui.jar")))
                .isEqualTo(Files.readAllBytes(DIST.resolve("aisdlc-ui-" + version + ".jar")));
        Path plugin = sb.userHomeDir.resolve("plugins").resolve("aisdlc");
        assertThat(plugin.resolve("agents").resolve("builder.agent.md")).isRegularFile();
        assertThat(sb.runner.installed).containsExactly("aisdlc", "team-x");
        assertThat(sb.said()).contains("doctor: OK");
    }
}
