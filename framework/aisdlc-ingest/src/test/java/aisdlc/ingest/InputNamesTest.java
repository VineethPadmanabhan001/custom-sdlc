package aisdlc.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import java.util.Set;
import org.junit.jupiter.api.Test;

class InputNamesTest {

    @Test
    void aNameFromAFileName() {
        assertThat(InputNames.fromFile("IA-12 Interface Agreement.docx")).isEqualTo("ia-12-interface-agreement");
        assertThat(InputNames.fromFile("C:\\work\\Café Résumé.md")).isEqualTo("cafe-resume");
        assertThat(InputNames.fromFile("--Notes__v2--.txt")).isEqualTo("notes-v2");
        assertThat(InputNames.fromFile("archive.tar.gz")).isEqualTo("archive-tar");
        assertThat(InputNames.fromFile("日本語.md")).isEqualTo("source");
        assertThat(InputNames.fromFile(".md")).isEqualTo("md");
        String longName = InputNames.fromFile("a".repeat(39) + " b and more.docx");
        assertThat(longName).isEqualTo("a".repeat(39)).hasSizeLessThanOrEqualTo(40);
        assertThat(InputNames.isValid(InputNames.fromFile("x".repeat(80) + ".md"))).isTrue();
    }

    @Test
    void uniqueAddsANumberAndNeverGivesDesign() {
        assertThat(InputNames.unique("ia", Set.of())).isEqualTo("ia");
        assertThat(InputNames.unique("ia", Set.of("ia", "ia-2"))).isEqualTo("ia-3");
        assertThat(InputNames.unique("design", Set.of())).isEqualTo("design-2");
        String forty = "b".repeat(40);
        assertThat(InputNames.unique(forty, Set.of(forty))).isEqualTo("b".repeat(38) + "-2");
    }

    @Test
    void requireNamesTheRule() {
        assertThat(InputNames.require("tech-notes")).isEqualTo("tech-notes");
        assertThatThrownBy(() -> InputNames.require("Tech Notes")).isInstanceOfSatisfying(AisdlcException.class, e -> {
            assertThat(e.exitCode()).isEqualTo(2);
            assertThat(e.getMessage()).contains("[a-z0-9][a-z0-9-]*").contains("40");
        });
        assertThatThrownBy(() -> InputNames.require("-x")).isInstanceOf(AisdlcException.class);
        assertThatThrownBy(() -> InputNames.require("x".repeat(41))).isInstanceOf(AisdlcException.class);
        assertThatThrownBy(() -> InputNames.require("design")).hasMessageContaining("reserved");
        assertThat(InputNames.isValid("design")).isFalse();
    }
}
