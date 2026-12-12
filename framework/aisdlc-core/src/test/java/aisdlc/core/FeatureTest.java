package aisdlc.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class FeatureTest {

    @Test
    void acceptsValidNames() {
        assertThat(Feature.isValid("order-status")).isTrue();
        assertThat(Feature.isValid("ab")).isTrue();
        assertThat(Feature.isValid("a1-b2-c3")).isTrue();
        assertThat(Feature.isValid("a".repeat(40))).isTrue();
        assertThat(Feature.require("order-status")).isEqualTo("order-status");
    }

    @Test
    void rejectsInvalidNames() {
        for (String bad : new String[] {null, "", "a", "a".repeat(41), "1abc", "-abc", "Abc", "ab_c", "ab c", "ab/c", "ab.c", "..", "é1"}) {
            assertThat(Feature.isValid(bad)).as("name %s", bad).isFalse();
        }
    }

    @Test
    void reservedNamesAreRejected() {
        assertThat(Feature.isValid("guard")).isFalse();
        assertThat(Feature.isValid("contract")).isFalse();
    }

    @Test
    void requireThrowsUsageErrorWithExitCode2() {
        assertThatThrownBy(() -> Feature.require("Bad Name"))
                .isInstanceOfSatisfying(AisdlcException.class, e -> {
                    assertThat(e.exitCode()).isEqualTo(2);
                    assertThat(e.getMessage()).contains("Bad Name");
                });
        assertThatThrownBy(() -> Feature.require(null)).isInstanceOf(AisdlcException.class);
        assertThatThrownBy(() -> Feature.require("guard")).hasMessageContaining("reserved");
    }
}
