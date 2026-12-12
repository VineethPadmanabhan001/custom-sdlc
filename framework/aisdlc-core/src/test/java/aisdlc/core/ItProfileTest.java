package aisdlc.core;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Proves the build's integration-test switch: a test tagged "it" runs only with {@code mvn -Pit}. Any module can tag its
 * own tests the same way, with no POM change.
 */
class ItProfileTest {

    @Test
    @Tag("it")
    void runsOnlyWithTheItProfile() {
        assertThat(Boolean.getBoolean("aisdlc.it.plain")).as("a plain build must not run tests tagged it").isFalse();
    }

    @Test
    void plainTestsRunInEveryBuild() {
        assertThat(true).isTrue();
    }
}
