package aisdlc.copilot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Section 5.1: the factory picks the provider by {@code ui.sdk} through {@link java.util.ServiceLoader}, and names the
 * fix when none answers. The providers here are registered by services files in temp folders, never in the test-jar.
 */
class EngineFactoryTest {

    @TempDir
    Path tmp;

    /** An engine that only remembers who made it. */
    public static final class StubEngine implements CopilotEngine {
        final String sdk;
        final EngineConnection connection;

        StubEngine(String sdk, EngineConnection connection) {
            this.sdk = sdk;
            this.connection = connection;
        }

        @Override
        public EngineStatus start() {
            throw new EngineException(EngineException.Kind.START_FAILED, "stub");
        }

        @Override
        public EngineStatus status() {
            throw new EngineException(EngineException.Kind.STOPPED, "stub");
        }

        @Override
        public List<String> models() {
            return List.of();
        }

        @Override
        public AgentSession open(SessionSpec spec, EngineListener listener) {
            throw new EngineException(EngineException.Kind.STOPPED, "stub");
        }

        @Override
        public AgentSession resume(String id, SessionSpec spec, EngineListener listener, boolean continuePendingWork) {
            throw new EngineException(EngineException.Kind.STOPPED, "stub");
        }

        @Override
        public void close() {
        }
    }

    static final AtomicInteger CREATED = new AtomicInteger();

    public static final class LegacyStub implements CopilotEngineProvider {
        @Override
        public String sdk() {
            return "legacy";
        }

        @Override
        public CopilotEngine create(EngineConnection connection) {
            CREATED.incrementAndGet();
            return new StubEngine("legacy", connection);
        }
    }

    public static final class CurrentStub implements CopilotEngineProvider {
        @Override
        public String sdk() {
            return "current";
        }

        @Override
        public CopilotEngine create(EngineConnection connection) {
            CREATED.incrementAndGet();
            return new StubEngine("current", connection);
        }
    }

    public static final class SecondLegacyStub implements CopilotEngineProvider {
        @Override
        public String sdk() {
            return "legacy";
        }

        @Override
        public CopilotEngine create(EngineConnection connection) {
            return new StubEngine("legacy-2", connection);
        }
    }

    public static final class BrokenStub implements CopilotEngineProvider {
        @Override
        public String sdk() {
            return "current";
        }

        @Override
        public CopilotEngine create(EngineConnection connection) {
            throw new NoClassDefFoundError("com/example/Missing");
        }
    }

    private ClassLoader loader(Class<?>... providers) throws Exception {
        Path dir = Files.createTempDirectory(tmp, "services");
        Path file = dir.resolve("META-INF/services/" + CopilotEngineProvider.class.getName());
        Files.createDirectories(file.getParent());
        StringBuilder text = new StringBuilder("# test providers\n");
        for (Class<?> p : providers) {
            text.append(p.getName()).append('\n');
        }
        Files.writeString(file, text.toString(), StandardCharsets.UTF_8);
        return new URLClassLoader(new URL[] {dir.toUri().toURL()}, getClass().getClassLoader());
    }

    private static final EngineConnection CLI = EngineConnection.cli(Path.of("C:\\tools\\copilot.exe"),
            ChildEnvironment.of(Map.of("PATH", "C:\\tools")));

    @Test
    void theProviderWhoseSdkIsUiSdkMakesTheEngine() throws Exception {
        ClassLoader l = loader(LegacyStub.class, CurrentStub.class);
        StubEngine legacy = (StubEngine) EngineFactory.create("legacy", CLI, l);
        assertThat(legacy.sdk).isEqualTo("legacy");
        assertThat(legacy.connection).isSameAs(CLI);
        assertThat(((StubEngine) EngineFactory.create(" Current ", CLI, l)).sdk).isEqualTo("current");
        assertThat(EngineFactory.available(l)).containsExactly("legacy", "current");
    }

    @Test
    void noProviderNamesUiSdkAndTheProbe() throws Exception {
        ClassLoader l = loader(LegacyStub.class, CurrentStub.class);
        assertThatThrownBy(() -> EngineFactory.create("next", CLI, l)).isInstanceOfSatisfying(EngineException.class,
                e -> {
                    assertThat(e.kind()).isEqualTo(EngineException.Kind.NOT_FOUND);
                    assertThat(e.getMessage()).contains("ui.sdk 'next'").contains("aisdlc doctor --probe")
                            .contains("legacy, current");
                });
        ClassLoader empty = loader();
        assertThatThrownBy(() -> EngineFactory.create("legacy", CLI, empty)).isInstanceOfSatisfying(
                EngineException.class, e -> assertThat(e.getMessage()).contains("ui.sdk 'legacy'")
                        .contains("has none").contains("aisdlc doctor --probe"));
        assertThatThrownBy(() -> EngineFactory.create(null, CLI, l)).isInstanceOf(EngineException.class);
    }

    @Test
    void mirrorIsRefusedForLegacyBeforeAnyProviderIsAsked() throws Exception {
        ClassLoader l = loader(LegacyStub.class, CurrentStub.class);
        EngineConnection mirror = EngineConnection.mirror(EngineConnection.MODE_IN_PROCESS, Map.of());
        int before = CREATED.get();
        assertThatThrownBy(() -> EngineFactory.create("legacy", mirror, l)).isInstanceOfSatisfying(
                EngineException.class, e -> assertThat(e.kind()).isEqualTo(EngineException.Kind.MIRROR_NEEDS_CURRENT));
        assertThat(CREATED.get()).isEqualTo(before);
        assertThat(((StubEngine) EngineFactory.create("current", mirror, l)).connection).isSameAs(mirror);
    }

    @Test
    void twoProvidersForOneSdkAreRefused() throws Exception {
        ClassLoader l = loader(LegacyStub.class, SecondLegacyStub.class);
        assertThatThrownBy(() -> EngineFactory.create("legacy", CLI, l)).isInstanceOfSatisfying(EngineException.class,
                e -> {
                    assertThat(e.kind()).isEqualTo(EngineException.Kind.START_FAILED);
                    assertThat(e.getMessage()).contains(LegacyStub.class.getName())
                            .contains(SecondLegacyStub.class.getName());
                });
    }

    @Test
    void aProviderThatCannotLoadIsNotedAndTheOthersStillWork() throws Exception {
        Path dir = Files.createTempDirectory(tmp, "services");
        Path file = dir.resolve("META-INF/services/" + CopilotEngineProvider.class.getName());
        Files.createDirectories(file.getParent());
        Files.writeString(file, "aisdlc.copilot.NoSuchProvider\n" + LegacyStub.class.getName() + "\n",
                StandardCharsets.UTF_8);
        ClassLoader l = new URLClassLoader(new URL[] {dir.toUri().toURL()}, getClass().getClassLoader());
        assertThat(((StubEngine) EngineFactory.create("legacy", CLI, l)).sdk).isEqualTo("legacy");
        assertThatThrownBy(() -> EngineFactory.create("current", CLI, l)).isInstanceOfSatisfying(EngineException.class,
                e -> assertThat(e.getMessage()).contains("could not load").contains("NoSuchProvider"));
    }

    @Test
    void aProviderThatFailsIsStartFailed() throws Exception {
        ClassLoader l = loader(BrokenStub.class);
        assertThatThrownBy(() -> EngineFactory.create("current", CLI, l)).isInstanceOfSatisfying(EngineException.class,
                e -> {
                    assertThat(e.kind()).isEqualTo(EngineException.Kind.START_FAILED);
                    assertThat(e.getCause()).isInstanceOf(NoClassDefFoundError.class);
                });
    }

    @Test
    void thisModuleRegistersNoProviderSoNoSettingSelectsTheFake() {
        // O-90: the fake engine is in the test-jar only, with no services file
        assertThat(EngineFactory.available()).doesNotContain(FakeCopilotEngine.SDK).isEmpty();
        assertThatThrownBy(() -> EngineFactory.create(FakeCopilotEngine.SDK, CLI)).isInstanceOfSatisfying(
                EngineException.class, e -> assertThat(e.kind()).isEqualTo(EngineException.Kind.NOT_FOUND));
    }

    @Test
    void aConnectionIsNeeded() {
        assertThatThrownBy(() -> EngineFactory.create("legacy", null)).isInstanceOf(IllegalArgumentException.class);
    }
}
