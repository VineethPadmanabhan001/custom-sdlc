package aisdlc.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.Config;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ReadersTest {

    @Test
    void theFormatComesFromTheExtensionWithCaseIgnored() {
        assertThat(Readers.format(Path.of("a.DOCX"))).isEqualTo("docx");
        assertThat(Readers.format(Path.of("a.md"))).isEqualTo("md");
        assertThat(Readers.format(Path.of("a.Markdown"))).isEqualTo("md");
        assertThat(Readers.format(Path.of("a.txt"))).isEqualTo("txt");
        assertThat(Readers.format(Path.of("a.htm"))).isEqualTo("html");
        assertThat(Readers.format(Path.of("a.HTML"))).isEqualTo("html");
        assertThat(Readers.format(Path.of("a.xlsx"))).isEqualTo("xlsx");
        assertThat(Readers.format(Path.of("a.pptx"))).isEqualTo("pptx");
        for (String other : new String[] {"a.doc", "a.xls", "a.ppt", "a.pdf", "a.csv", "README", "a.docx.bak"}) {
            assertThat(Readers.format(Path.of(other))).as(other).isNull();
        }
    }

    @Test
    void otherFormatsAreRefusedWithWhatToDo() {
        assertThat(Readers.refusal(Path.of("C:/work/IA-12.pdf")))
                .isEqualTo("IA-12.pdf: this format is not read; save it as .docx, .xlsx, .pptx, .md or .txt and add it again");
        assertThatThrownBy(() -> Readers.read(Path.of("old.doc"), InputSettings.DEFAULTS))
                .isInstanceOfSatisfying(AisdlcException.class, e -> {
                    assertThat(e.exitCode()).isEqualTo(2);
                    assertThat(e.getMessage()).startsWith("old.doc: this format is not read");
                });
    }

    @Test
    void settingsComeFromTheConfigurationWithDefaults() {
        assertThat(InputSettings.of(Config.of(Map.of(), Map.of(), Map.of()))).isEqualTo(InputSettings.DEFAULTS);
        assertThat(InputSettings.DEFAULTS.maxFileMb()).isEqualTo(20);
        assertThat(InputSettings.DEFAULTS.txtSplitLines()).isEqualTo(200);
        Config c = Config.of(Map.of("inputs", Map.of("maxFileMb", 5)), Map.of(), Map.of("inputs", Map.of("txtSplitLines", 50)));
        assertThat(InputSettings.of(c)).isEqualTo(new InputSettings(5, 50));
        assertThat(InputSettings.of(c).maxFileBytes()).isEqualTo(5L * 1024 * 1024);
        assertThatThrownBy(() -> new InputSettings(0, 200)).isInstanceOf(AisdlcException.class);
    }
}
