package aisdlc.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JsonTest {

    @TempDir
    Path tmp;

    @JsonPropertyOrder({"zeta", "alpha", "mid"})
    public static class Sample {
        public String mid = "m";
        public String alpha = "a";
        public String zeta = "z";
    }

    @Test
    void prettyUsesFixedKeyOrderTwoSpacesAndLf() {
        String text = Json.pretty(new Sample());
        assertThat(text).isEqualTo("{\n  \"zeta\": \"z\",\n  \"alpha\": \"a\",\n  \"mid\": \"m\"\n}");
        assertThat(text).doesNotContain("\r");
    }

    @Test
    void linkedHashMapKeepsInsertionOrderAndEmptyContainersAreCompact() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("b", 1);
        m.put("a", List.of());
        m.put("c", Map.of());
        m.put("d", List.of(1, 2));
        assertThat(Json.pretty(m)).isEqualTo("{\n  \"b\": 1,\n  \"a\": [],\n  \"c\": {},\n  \"d\": [\n    1,\n    2\n  ]\n}");
        assertThat(Json.compact(m)).isEqualTo("{\"b\":1,\"a\":[],\"c\":{},\"d\":[1,2]}");
    }

    @Test
    void writeIsUtf8WithoutBomEndsWithOneLfAndRoundTrips() throws Exception {
        Path f = tmp.resolve("sub/x.json");
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("text", "café — line1\nline2");
        Json.write(f, m);
        byte[] bytes = Files.readAllBytes(f);
        assertThat(bytes[0]).isEqualTo((byte) '{');
        String s = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        assertThat(s).endsWith("}\n").doesNotContain("\r").contains("café");
        assertThat(Json.readTree(f).get("text").asText()).isEqualTo("café — line1\nline2");
        assertThat(Json.read(f, Map.class)).containsKey("text");
        try (var list = Files.list(f.getParent())) {
            assertThat(list.count()).isEqualTo(1); // no temp file left behind
        }
    }

    @Test
    void readDropsBomAndUnknownFieldsAreIgnored() throws Exception {
        Path f = tmp.resolve("bom.json");
        Files.write(f, ("﻿{\"alpha\":\"A\",\"extra\":1}").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThat(Json.read(f, Sample.class).alpha).isEqualTo("A");
    }

    @Test
    void invalidJsonIsAUsageError() {
        assertThatThrownBy(() -> Json.parse("{nope"))
                .isInstanceOfSatisfying(AisdlcException.class, e -> assertThat(e.exitCode()).isEqualTo(2));
    }

    @Test
    void yamlRoundTripKeepsOrderAndQuotesAmbiguousStrings() throws Exception {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("openapi", "3.0.3");
        m.put("flag", "on");
        m.put("num", "123");
        m.put("list", List.of("a", "b"));
        m.put("nested", Map.of("k", "v"));
        String yaml = Json.toYaml(m);
        assertThat(yaml).doesNotContain("\r").doesNotStartWith("---");
        assertThat(yaml.indexOf("openapi")).isLessThan(yaml.indexOf("flag"));
        Path f = tmp.resolve("o.yaml");
        Json.writeYaml(f, m);
        Map<String, Object> back = Json.readYamlMap(f);
        assertThat(back.get("openapi")).isEqualTo("3.0.3");
        assertThat(back.get("num")).isEqualTo("123");
        assertThat(String.valueOf(back.get("flag"))).isIn("on", "true");
        assertThat(back.keySet()).containsExactly("openapi", "flag", "num", "list", "nested");
        assertThat(Json.parseYaml("a: 1").get("a").asInt()).isEqualTo(1);
        assertThat(Json.readYamlTree(f).has("list")).isTrue();
    }

    @Test
    void emptyYamlFileIsAnEmptyMapAndNonMapIsRejected() throws Exception {
        Path f = tmp.resolve("e.yaml");
        Files.writeString(f, "# only a comment\n");
        assertThat(Json.readYamlMap(f)).isEmpty();
        Files.writeString(f, "- a\n- b\n");
        assertThatThrownBy(() -> Json.readYamlMap(f)).isInstanceOf(AisdlcException.class);
    }

    @Test
    void textFilesNormaliseNewlines() throws Exception {
        Path f = tmp.resolve("t.txt");
        TextFiles.write(f, "a\r\nb\rc\n");
        assertThat(new String(Files.readAllBytes(f), java.nio.charset.StandardCharsets.UTF_8)).isEqualTo("a\nb\nc\n");
        TextFiles.writeAtomic(f, "x\r\ny");
        assertThat(TextFiles.read(f)).isEqualTo("x\ny");
    }
}
