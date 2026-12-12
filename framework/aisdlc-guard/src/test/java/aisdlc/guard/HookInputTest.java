package aisdlc.guard;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class HookInputTest {

    @Test
    void readsTheCliFormatOfVersion1096() {
        String raw = "{\"sessionId\":\"s1\",\"timestamp\":1,\"cwd\":\"C:\\\\spike\\\\repo-a\",\"toolName\":\"powershell\","
                + "\"toolArgs\":{\"command\":\"git push origin HEAD\",\"description\":\"d\"},\"traceparent\":\"00-x\"}";
        HookInput in = HookInput.parse(raw);
        assertThat(in.parsed()).isTrue();
        assertThat(in.toolName()).isEqualTo("powershell");
        assertThat(in.command()).isEqualTo("git push origin HEAD");
        assertThat(in.cwd()).isEqualTo("C:\\spike\\repo-a");
        assertThat(in.sessionId()).isEqualTo("s1");
        assertThat(in.raw()).isEqualTo(raw);
    }

    @Test
    void readsEditPaths() {
        HookInput in = HookInput.parse("{\"toolName\":\"edit\",\"toolArgs\":{\"path\":\"C:\\\\r\\\\a.txt\",\"old_str\":\"\","
                + "\"new_str\":\"x\"}}");
        assertThat(in.paths()).containsExactly("C:\\r\\a.txt");
        assertThat(in.command()).isEmpty();
    }

    @Test
    void acceptsOtherSpellingsAndStringArguments() {
        assertThat(HookInput.parse("{\"tool_name\":\"bash\",\"tool_input\":{\"cmd\":\"ls\"}}").command()).isEqualTo("ls");
        assertThat(HookInput.parse("{\"tool\":\"bash\",\"arguments\":\"{\\\"command\\\":\\\"ls -la\\\"}\"}").command())
                .isEqualTo("ls -la");
        assertThat(HookInput.parse("{\"toolName\":\"bash\",\"toolArgs\":\"plain words\"}").command())
                .isEqualTo("plain words");
        assertThat(HookInput.parse("{\"toolName\":\"edit\",\"input\":{\"file_path\":\"a\",\"paths\":[\"b\",\"c\"]}}").paths())
                .containsExactly("a", "b", "c");
        assertThat(HookInput.parse("{\"toolName\":\"apply_patch\",\"toolArgs\":{\"input\":\"*** Update File: x/y.md\\n+a\"}}")
                .paths()).containsExactly("x/y.md");
        assertThat(HookInput.parse("{\"toolName\":\"x\",\"toolArgs\":{\"command\":[\"git\",\"push\"]}}").command())
                .isEqualTo("git push");
    }

    @Test
    void neverThrowsOnOddInput() {
        for (String s : new String[] {null, "", "  ", "nope", "[]", "42", "\"x\"", "{", "{\"toolName\":5}",
            "{\"toolArgs\":[1]}", "{\"toolName\":null,\"toolArgs\":null}"}) {
            HookInput in = HookInput.parse(s);
            assertThat(in.toolName()).isNotNull();
            assertThat(in.command()).isNotNull();
            assertThat(in.paths()).isNotNull();
            assertThat(in.raw()).isNotNull();
        }
        assertThat(HookInput.parse("nope").parseProblem()).contains("not valid JSON");
        assertThat(HookInput.parse("").parseProblem()).contains("empty");
        assertThat(HookInput.parse("[]").parseProblem()).contains("not a JSON object");
        assertThat(HookInput.parse("{\"toolName\":5}").parsed()).isTrue();
    }

    @Test
    void ignoresAByteOrderMark() {
        assertThat(HookInput.parse("\uFEFF{\"toolName\":\"edit\"}").toolName()).isEqualTo("edit");
    }
}
