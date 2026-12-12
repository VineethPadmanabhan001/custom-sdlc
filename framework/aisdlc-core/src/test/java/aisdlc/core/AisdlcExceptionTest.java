package aisdlc.core;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AisdlcExceptionTest {

    @Test
    void exitCodes() {
        assertThat(AisdlcException.OK).isZero();
        assertThat(AisdlcException.checkFailed("x").exitCode()).isEqualTo(1);
        assertThat(AisdlcException.usage("x").exitCode()).isEqualTo(2);
        assertThat(AisdlcException.refused("x").exitCode()).isEqualTo(3);
        assertThat(AisdlcException.internal("x").exitCode()).isEqualTo(4);
        assertThat(AisdlcException.internal("x", new RuntimeException("c")).getCause()).hasMessage("c");
        assertThat(new AisdlcException(3, "m").getMessage()).isEqualTo("m");
        assertThat(new ConflictException("c").exitCode()).isEqualTo(3);
    }
}
