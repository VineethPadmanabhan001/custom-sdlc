package aisdlc.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FeatureResolverTest {

    @TempDir
    Path repo;

    @Test
    void explicitFeatureIsValidatedAndUsed() {
        assertThat(FeatureResolver.resolve(repo, "order-status")).isEqualTo("order-status");
        assertThatThrownBy(() -> FeatureResolver.resolve(repo, "Order Status"))
                .isInstanceOfSatisfying(AisdlcException.class, e -> assertThat(e.exitCode()).isEqualTo(2));
    }

    @Test
    void theOnlyFeatureInLocalStateIsUsed() {
        TestSupport.startFeature(repo, "order-status");
        assertThat(FeatureResolver.resolve(repo, null)).isEqualTo("order-status");
        assertThat(FeatureResolver.resolve(repo, " ")).isEqualTo("order-status");
    }

    @Test
    void noFeatureExitsWithUsageAndAHint() {
        assertThatThrownBy(() -> FeatureResolver.resolve(repo, null))
                .isInstanceOfSatisfying(AisdlcException.class, e -> {
                    assertThat(e.exitCode()).isEqualTo(2);
                    assertThat(e.getMessage()).contains("no feature found").contains("aisdlc start");
                });
    }

    @Test
    void severalFeaturesExitWithUsageAndTheirNames() {
        TestSupport.startFeature(repo, "order-status");
        TestSupport.startFeature(repo, "refunds");
        assertThatThrownBy(() -> FeatureResolver.resolve(repo, null))
                .isInstanceOfSatisfying(AisdlcException.class, e -> {
                    assertThat(e.exitCode()).isEqualTo(2);
                    assertThat(e.getMessage()).contains("several features").contains("order-status").contains("refunds");
                });
    }
}
