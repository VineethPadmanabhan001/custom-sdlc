package aisdlc.build;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.contract.OpenApiModel;
import aisdlc.core.Json;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ContractCallsTest {

    @TempDir
    Path repo;

    private OpenApiModel model() {
        return OpenApiModel.parse(Json.parseYaml(Fixtures.CONTRACT));
    }

    private static ContractCalls.Call call(String method, String path, int status, boolean valid, String test) {
        return ContractCalls.parseLine(Fixtures.call(method, path, status, valid, test));
    }

    @Test
    void matchesPathTemplatesAfterRemovingTheServersBasePath() {
        ContractCalls.Analysis a = ContractCalls.analyze(model(), List.of(
                call("GET", "/api/v1/orders/A-1001/status", 200, true, "p.T#a"),
                call("GET", "/v1/orders/A-1002/status", 200, true, "p.T#b"),
                call("GET", "/api/v1/orders/A-1001/status?verbose=1", 200, true, "p.T#c")));
        assertThat(a.calls()).isEqualTo(3);
        assertThat(a.unmatched()).isEmpty();
        assertThat(a.uncoveredOperations()).containsExactly("POST /v1/orders", "GET /v1/orders/search");
    }

    @Test
    void aLiteralPathBeatsATemplatedOne() {
        OpenApiModel m = OpenApiModel.parse(Json.parseYaml("""
                openapi: 3.0.3
                info: { title: t, version: "1" }
                paths:
                  /orders/{id}: { get: { responses: { "200": { description: ok } } } }
                  /orders/search: { get: { responses: { "200": { description: ok } } } }
                """));
        ContractCalls.Analysis a = ContractCalls.analyze(m, List.of(call("GET", "/orders/search", 200, true, "t")));
        assertThat(a.uncoveredOperations()).containsExactly("GET /orders/{id}");
    }

    @Test
    void responseCodesAreMatchedExactlyAndByRangeAndDefaultIsIgnored() {
        ContractCalls.Analysis none = ContractCalls.analyze(model(), List.of(call("GET", "/api/v1/orders/1/status", 200, true, "t")));
        assertThat(none.uncoveredResponses()).containsExactly("GET /v1/orders/{orderId}/status 404", "GET /v1/orders/{orderId}/status 4XX");
        ContractCalls.Analysis four = ContractCalls.analyze(model(), List.of(
                call("GET", "/api/v1/orders/1/status", 200, true, "t"), call("GET", "/api/v1/orders/1/status", 404, true, "t")));
        // 404 also covers the 4XX range
        assertThat(four.uncoveredResponses()).isEmpty();
        ContractCalls.Analysis range = ContractCalls.analyze(model(), List.of(
                call("GET", "/api/v1/orders/1/status", 200, true, "t"), call("GET", "/api/v1/orders/1/status", 409, true, "t")));
        assertThat(range.uncoveredResponses()).containsExactly("GET /v1/orders/{orderId}/status 404");
        assertThat(ContractCalls.codeMatches("4XX", 400)).isTrue();
        assertThat(ContractCalls.codeMatches("4xx", 500)).isFalse();
        assertThat(ContractCalls.codeMatches("default", 200)).isFalse();
    }

    @Test
    void violationsAreTheCallsThatWereNotValid() {
        ContractCalls.Analysis a = ContractCalls.analyze(model(), List.of(
                call("GET", "/api/v1/orders/1/status", 200, false, "p.OrderStatusContractTest#known"),
                call("DELETE", "/api/v1/orders/1", 204, true, "p.T#x")));
        assertThat(a.violations()).hasSize(1);
        PrecheckResult.Violation v = a.violations().get(0);
        assertThat(v.operation).isEqualTo("GET /v1/orders/{orderId}/status");
        assertThat(v.status).isEqualTo(200);
        assertThat(v.test).isEqualTo("p.OrderStatusContractTest#known");
        assertThat(v.message).isEqualTo("missing orderId");
        assertThat(a.invalidTests()).containsExactly("p.OrderStatusContractTest#known");
        assertThat(a.unmatched()).containsExactly("DELETE /v1/orders/1");
    }

    @Test
    void readsTheCallsOfEveryModuleAndSkipsBrokenLines() throws Exception {
        Fixtures.calls(repo, "", Fixtures.call("GET", "/a", 200, true, "t"), "not json", "{\"path\":\"/x\"}", "");
        Fixtures.calls(repo, "svc", Fixtures.call("POST", "/b", 201, true, "t"));
        List<ContractCalls.Call> calls = ContractCalls.read(repo);
        assertThat(calls).extracting(ContractCalls.Call::method).containsExactlyInAnyOrder("GET", "POST");
    }

    @Test
    void violationsMayBeObjectsWithAMessage() {
        ContractCalls.Call c = ContractCalls.parseLine(
                "{\"method\":\"get\",\"path\":\"/a\",\"status\":200,\"valid\":false,\"violations\":[{\"message\":\"m1\"},\"m2\"]}");
        assertThat(c.method()).isEqualTo("GET");
        assertThat(c.violations()).containsExactly("m1", "m2");
    }

    @Test
    void cleanDeletesTargetAisdlcOfEveryModuleOnly() throws Exception {
        Fixtures.calls(repo, "", "{}");
        Fixtures.calls(repo, "svc", "{}");
        Fixtures.write(repo.resolve("other/aisdlc/keep.txt"), "x");
        ContractCalls.clean(repo);
        assertThat(repo.resolve("target/aisdlc")).doesNotExist();
        assertThat(repo.resolve("svc/target/aisdlc")).doesNotExist();
        assertThat(repo.resolve("other/aisdlc/keep.txt")).exists();
    }

    @Test
    void serviceModeComesFromTheGeneratedProperties() throws Exception {
        assertThat(ContractCalls.serviceMode(repo)).isNull();
        Fixtures.write(repo.resolve("svc/src/test/resources/aisdlc-contract.properties"),
                "contract.file=../docs/aisdlc/contract/orders-api.effective.yaml\ncontract.mode=report\n");
        assertThat(ContractCalls.serviceMode(repo)).isEqualTo("report");
        assertThat(Files.exists(repo.resolve("svc"))).isTrue();
    }

    @Test
    void basePathsComeFromServersWithVariablesAndFromSwagger2() {
        OpenApiModel m3 = OpenApiModel.parse(Json.parseYaml("""
                openapi: 3.0.3
                info: { title: t, version: "1" }
                servers:
                  - url: "https://{host}/svc/{ver}/"
                    variables: { host: { default: h.example.test }, ver: { default: v2 } }
                  - url: /plain
                paths: {}
                """));
        assertThat(ContractCalls.basePaths(m3)).containsExactly("/svc/v2", "/plain");
        OpenApiModel m2 = OpenApiModel.parse(Json.parseYaml("swagger: '2.0'\ninfo: { title: t, version: '1' }\nbasePath: /v1\npaths: {}\n"));
        assertThat(ContractCalls.basePaths(m2)).containsExactly("/v1");
    }
}
