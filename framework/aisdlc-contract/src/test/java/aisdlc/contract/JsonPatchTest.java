package aisdlc.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

class JsonPatchTest {

    private static JsonNode j(String json) {
        return Json.parse(json);
    }

    private static JsonNode apply(String doc, String ops) {
        return JsonPatch.apply(j(doc), j(ops), "t/D-001");
    }

    @Test
    void addToAnObjectAddsAndReplaces() {
        assertThat(apply("{\"a\":1}", "[{\"op\":\"add\",\"path\":\"/b\",\"value\":{\"c\":2}}]")).isEqualTo(j("{\"a\":1,\"b\":{\"c\":2}}"));
        assertThat(apply("{\"a\":1}", "[{\"op\":\"add\",\"path\":\"/a\",\"value\":9}]")).isEqualTo(j("{\"a\":9}"));
    }

    @Test
    void addToAnArrayInsertsAtTheIndexAndAppendsWithDash() {
        assertThat(apply("{\"l\":[1,2]}", "[{\"op\":\"add\",\"path\":\"/l/1\",\"value\":9}]")).isEqualTo(j("{\"l\":[1,9,2]}"));
        assertThat(apply("{\"l\":[1,2]}", "[{\"op\":\"add\",\"path\":\"/l/2\",\"value\":9}]")).isEqualTo(j("{\"l\":[1,2,9]}"));
        assertThat(apply("{\"l\":[1,2]}", "[{\"op\":\"add\",\"path\":\"/l/-\",\"value\":9}]")).isEqualTo(j("{\"l\":[1,2,9]}"));
        assertThatThrownBy(() -> apply("{\"l\":[1,2]}", "[{\"op\":\"add\",\"path\":\"/l/3\",\"value\":9}]"))
                .isInstanceOf(JsonPatch.PatchException.class).hasMessageContaining("outside the list of 2");
    }

    @Test
    void addWithTheEmptyPathReplacesTheDocument() {
        assertThat(apply("{\"a\":1}", "[{\"op\":\"add\",\"path\":\"\",\"value\":[1]}]")).isEqualTo(j("[1]"));
    }

    @Test
    void removeTakesAKeyOrAnElementAndNeedsItToExist() {
        assertThat(apply("{\"a\":1,\"b\":2}", "[{\"op\":\"remove\",\"path\":\"/a\"}]")).isEqualTo(j("{\"b\":2}"));
        assertThat(apply("{\"l\":[1,2,3]}", "[{\"op\":\"remove\",\"path\":\"/l/1\"}]")).isEqualTo(j("{\"l\":[1,3]}"));
        assertThatThrownBy(() -> apply("{\"a\":1}", "[{\"op\":\"remove\",\"path\":\"/b\"}]")).isInstanceOf(JsonPatch.PatchException.class)
                .hasMessageContaining("nothing at /b");
        assertThatThrownBy(() -> apply("{\"l\":[1]}", "[{\"op\":\"remove\",\"path\":\"/l/1\"}]")).isInstanceOf(JsonPatch.PatchException.class);
    }

    @Test
    void replaceNeedsTheTargetToExist() {
        assertThat(apply("{\"a\":1}", "[{\"op\":\"replace\",\"path\":\"/a\",\"value\":[2]}]")).isEqualTo(j("{\"a\":[2]}"));
        assertThat(apply("{\"l\":[1,2]}", "[{\"op\":\"replace\",\"path\":\"/l/1\",\"value\":7}]")).isEqualTo(j("{\"l\":[1,7]}"));
        assertThat(apply("{\"a\":1}", "[{\"op\":\"replace\",\"path\":\"\",\"value\":5}]")).isEqualTo(j("5"));
        assertThatThrownBy(() -> apply("{\"a\":1}", "[{\"op\":\"replace\",\"path\":\"/z\",\"value\":1}]"))
                .isInstanceOf(JsonPatch.PatchException.class);
    }

    @Test
    void moveTakesTheValueFromOnePlaceToAnother() {
        assertThat(apply("{\"a\":{\"x\":1},\"b\":2}", "[{\"op\":\"move\",\"from\":\"/a/x\",\"path\":\"/c\"}]"))
                .isEqualTo(j("{\"a\":{},\"b\":2,\"c\":1}"));
        assertThat(apply("{\"l\":[1,2,3]}", "[{\"op\":\"move\",\"from\":\"/l/0\",\"path\":\"/l/-\"}]")).isEqualTo(j("{\"l\":[2,3,1]}"));
        assertThat(apply("{\"a\":1}", "[{\"op\":\"move\",\"from\":\"/a\",\"path\":\"/a\"}]")).isEqualTo(j("{\"a\":1}"));
        assertThatThrownBy(() -> apply("{\"a\":{\"b\":1}}", "[{\"op\":\"move\",\"from\":\"/a\",\"path\":\"/a/b/c\"}]"))
                .hasMessageContaining("cannot move into itself");
        assertThatThrownBy(() -> apply("{\"a\":1}", "[{\"op\":\"move\",\"from\":\"/q\",\"path\":\"/c\"}]"))
                .isInstanceOf(JsonPatch.PatchException.class);
    }

    @Test
    void copyKeepsTheSourceAndGivesACopy() {
        JsonNode r = apply("{\"a\":{\"x\":[1]}}", "[{\"op\":\"copy\",\"from\":\"/a\",\"path\":\"/b\"},{\"op\":\"add\",\"path\":\"/b/x/-\",\"value\":2}]");
        assertThat(r).isEqualTo(j("{\"a\":{\"x\":[1]},\"b\":{\"x\":[1,2]}}"));
    }

    @Test
    void testPassesOrFailsWithBothValuesInTheMessage() {
        assertThat(apply("{\"a\":{\"b\":[1,2]}}", "[{\"op\":\"test\",\"path\":\"/a\",\"value\":{\"b\":[1,2]}}]")).isEqualTo(j("{\"a\":{\"b\":[1,2]}}"));
        assertThat(apply("{\"a\":1}", "[{\"op\":\"test\",\"path\":\"/a\",\"value\":1.0}]")).isEqualTo(j("{\"a\":1}"));
        assertThatThrownBy(() -> apply("{\"a\":\"x\"}", "[{\"op\":\"test\",\"path\":\"/a\",\"value\":\"y\"}]"))
                .isInstanceOf(JsonPatch.PatchException.class)
                .hasMessageContaining("the test failed: the value is \"x\", not \"y\"");
    }

    @Test
    void pointerEscapesAreHonoured() {
        JsonNode doc = j("{\"/v1/orders\":{\"a~b\":1}}");
        assertThat(apply(doc.toString(), "[{\"op\":\"replace\",\"path\":\"/~1v1~1orders/a~0b\",\"value\":2}]")).isEqualTo(j("{\"/v1/orders\":{\"a~b\":2}}"));
        assertThat(JsonPatch.tokens("/a~1b/c~0d")).containsExactly("a/b", "c~d");
        assertThat(JsonPatch.tokens("")).isEmpty();
        assertThatThrownBy(() -> JsonPatch.tokens("/a~2")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> JsonPatch.tokens("a")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void atOrUnderComparesWholeTokens() {
        assertThat(JsonPatch.isAtOrUnder("/a/b", "/a")).isTrue();
        assertThat(JsonPatch.isAtOrUnder("/a", "/a")).isTrue();
        assertThat(JsonPatch.isAtOrUnder("/ab", "/a")).isFalse();
        assertThat(JsonPatch.isAtOrUnder("/a", "/a/b")).isFalse();
        assertThat(JsonPatch.isAtOrUnder("/~1x/y", "/~1x")).isTrue();
    }

    @Test
    void errorsNameThePatchAndTheOpIndex() {
        assertThatThrownBy(() -> apply("{\"a\":1}", "[{\"op\":\"add\",\"path\":\"/b\",\"value\":1},{\"op\":\"remove\",\"path\":\"/zz\"}]"))
                .isInstanceOf(AisdlcException.class)
                .hasMessageStartingWith("patch t/D-001, op 1: ")
                .hasMessageContaining("remove /zz");
        assertThatThrownBy(() -> apply("{}", "[{\"op\":\"frob\",\"path\":\"/a\"}]")).hasMessageContaining("patch t/D-001, op 0: ");
        assertThatThrownBy(() -> apply("{}", "{\"op\":\"add\"}")).hasMessageContaining("patch t/D-001: the ops are not a list");
    }

    @Test
    void shapeProblemsAreFoundWithoutApplying() {
        assertThat(JsonPatch.shapeProblems(j("[{\"op\":\"add\",\"path\":\"/a\"},{\"op\":\"move\",\"path\":\"/a\"},{\"path\":\"/x\"}]")))
                .hasSize(3).anyMatch(s -> s.startsWith("op 0: add has no 'value'")).anyMatch(s -> s.startsWith("op 1: move has no 'from'"));
        assertThat(JsonPatch.shapeProblems(j("[{\"op\":\"remove\",\"path\":\"/a\"}]"))).isEmpty();
    }

    @Test
    void theInputIsNeverChanged() {
        JsonNode doc = j("{\"a\":[1]}");
        JsonPatch.apply(doc, j("[{\"op\":\"add\",\"path\":\"/a/-\",\"value\":2}]"), "t");
        assertThat(doc).isEqualTo(j("{\"a\":[1]}"));
    }

    @Test
    void anArrayIndexMustBeCanonical() {
        assertThatThrownBy(() -> apply("{\"l\":[1,2]}", "[{\"op\":\"remove\",\"path\":\"/l/01\"}]")).hasMessageContaining("not an array index");
        assertThatThrownBy(() -> apply("{\"l\":[1,2]}", "[{\"op\":\"remove\",\"path\":\"/l/x\"}]")).hasMessageContaining("not an array index");
    }
}
