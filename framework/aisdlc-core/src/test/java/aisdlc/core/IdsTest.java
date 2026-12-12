package aisdlc.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class IdsTest {

    @TempDir
    Path tmp;

    @Test
    void randomFormats() {
        assertThat(Ids.token()).matches("[0-9a-f]{32}");
        assertThat(Ids.stepId()).matches("S-[0-9a-f]{12}");
        assertThat(Ids.runId()).matches("R-[0-9a-f]{12}");
        assertThat(Ids.briefId()).matches("[0-9a-f]{16}");
        assertThat(Ids.randomHex(3)).hasSize(6);
        assertThat(Ids.token()).isNotEqualTo(Ids.token());
    }

    @Test
    void sha256KnownValues() throws Exception {
        String abc = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
        assertThat(Ids.sha256("abc")).isEqualTo(abc);
        assertThat(Ids.sha256("abc".getBytes())).isEqualTo(abc);
        Path f = tmp.resolve("f.txt");
        Files.writeString(f, "abc");
        assertThat(Ids.sha256(f)).isEqualTo(abc);
        assertThat(Ids.sha256("")).isEqualTo("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
    }

    @Test
    void sequentialIds() {
        assertThat(Ids.format("GQ", 3, 3)).isEqualTo("GQ-003");
        assertThat(Ids.format("F", 1234, 3)).isEqualTo("F-1234");
        assertThat(Ids.next("GQ", List.of(), 3)).isEqualTo("GQ-001");
        assertThat(Ids.next("GQ", List.of("GQ-001", "GQ-007", "F-009", "GQ-x"), 3)).isEqualTo("GQ-008");
    }
}
