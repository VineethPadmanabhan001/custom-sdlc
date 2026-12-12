package aisdlc.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;

class OpenApiModelTest {

    private static OpenApiModel sample() throws IOException {
        return OpenApiModel.parse(Json.parseYaml(TestSupport.resourceText(TestSupport.YAML)));
    }

    private static OpenApiModel yaml(String text) {
        return OpenApiModel.parse(Json.parseYaml(text));
    }

    @Test
    void readsOperationsAndResponsesOfTheSample() throws IOException {
        OpenApiModel m = sample();
        assertThat(m.version()).isEqualTo("3.0.3");
        assertThat(m.isSwagger2()).isFalse();
        assertThat(m.operations()).hasSize(1);
        OpenApiModel.Operation op = m.operations().get(0);
        assertThat(op.method()).isEqualTo("get");
        assertThat(op.path()).isEqualTo("/v1/orders/{orderNumber}/status");
        assertThat(op.operationId()).isEqualTo("getOrderStatus");
        assertThat(op.label()).isEqualTo("GET /v1/orders/{orderNumber}/status");
        assertThat(op.pointer()).isEqualTo("/paths/~1v1~1orders~1{orderNumber}~1status/get");
        assertThat(op.parameters()).containsExactly(new OpenApiModel.Parameter("orderNumber", "path", true));
        assertThat(op.responses().keySet()).containsExactly("200", "401", "403", "404");
        assertThat(op.responses().get("404").schema()).isNull();
        OpenApiModel.Response ok = op.successResponse().orElseThrow();
        assertThat(ok.status()).isEqualTo("200");
        assertThat(ok.schema().refName()).isEqualTo("OrderStatus");
        assertThat(ok.schema().pointer()).isEqualTo("/components/schemas/OrderStatus");
    }

    @Test
    void resolvesRefsToPropertiesWithPathsAndPointers() throws IOException {
        OpenApiModel.Schema root = sample().operations().get(0).successResponse().orElseThrow().schema();
        List<OpenApiModel.Flat> flat = OpenApiModel.flatten(root);
        assertThat(flat.stream().map(OpenApiModel.Flat::path)).containsExactly("orderNumber", "customerReference", "status",
                "createdAt", "shipment", "shipment.trackingNumber", "shipment.carrierCode", "shipment.estimatedDelivery",
                "shipment.lastLocation", "payment", "payment.status", "payment.amount", "payment.currency");
        assertThat(OpenApiModel.leaves(root)).hasSize(11);

        OpenApiModel.Flat status = flat.stream().filter(f -> f.path().equals("status")).findFirst().orElseThrow();
        assertThat(status.valueType()).isEqualTo("string");
        assertThat(status.valueEnum()).containsExactly("NEW", "PROCESSING", "SHIPPED", "DELIVERED", "CANCELLED");
        assertThat(status.required()).isTrue();
        assertThat(status.pointer()).isEqualTo("/components/schemas/OrderStatus/properties/status");

        OpenApiModel.Flat created = flat.stream().filter(f -> f.path().equals("createdAt")).findFirst().orElseThrow();
        assertThat(created.valueFormat()).isEqualTo("date-time");

        OpenApiModel.Flat carrier = flat.stream().filter(f -> f.path().equals("shipment.carrierCode")).findFirst().orElseThrow();
        assertThat(carrier.pointer()).isEqualTo("/components/schemas/Shipment/properties/carrierCode");
        assertThat(carrier.required()).isFalse();
        assertThat(carrier.leaf()).isTrue();
        assertThat(flat.stream().filter(f -> f.path().equals("shipment")).findFirst().orElseThrow().leaf()).isFalse();

        OpenApiModel.Flat amount = flat.stream().filter(f -> f.path().equals("payment.amount")).findFirst().orElseThrow();
        assertThat(amount.valueType()).isEqualTo("number");
        assertThat(amount.valueFormat()).isEqualTo("double");
        assertThat(flat.stream().filter(f -> f.path().equals("orderNumber")).findFirst().orElseThrow().required()).isTrue();
        assertThat(flat.stream().filter(f -> f.path().equals("customerReference")).findFirst().orElseThrow().required()).isFalse();
    }

    @Test
    void arraysUseBracketsInPaths() {
        OpenApiModel m = yaml("""
                openapi: 3.1.0
                paths:
                  /orders:
                    get:
                      responses:
                        "200":
                          description: ok
                          content:
                            application/json:
                              schema:
                                type: object
                                required: [lines]
                                properties:
                                  tags:
                                    type: array
                                    items: { type: string }
                                  lines:
                                    type: array
                                    items:
                                      $ref: "#/components/schemas/Line"
                components:
                  schemas:
                    Line:
                      type: object
                      required: [sku]
                      properties:
                        sku: { type: string }
                        qty: { type: [integer, "null"] }
                        parts:
                          type: array
                          items:
                            type: object
                            properties:
                              code: { type: string }
                """);
        OpenApiModel.Schema root = m.operations().get(0).successResponse().orElseThrow().schema();
        List<OpenApiModel.Flat> flat = OpenApiModel.flatten(root);
        assertThat(flat.stream().map(OpenApiModel.Flat::path)).containsExactly("tags[]", "lines[]", "lines[].sku",
                "lines[].qty", "lines[].parts[]", "lines[].parts[].code");
        assertThat(flat.get(0).leaf()).isTrue();
        assertThat(flat.get(0).valueType()).isEqualTo("string");
        assertThat(flat.get(1).leaf()).isFalse();
        assertThat(flat.get(2).required()).isTrue();
        assertThat(flat.get(3).valueType()).isEqualTo("integer");
        assertThat(flat.get(2).pointer()).isEqualTo("/components/schemas/Line/properties/sku");
        assertThat(flat.get(5).pointer()).isEqualTo("/components/schemas/Line/properties/parts/items/properties/code");
    }

    @Test
    void allOfMergesPropertiesAndRequiredLists() {
        OpenApiModel m = yaml("""
                openapi: 3.0.0
                paths:
                  /a:
                    get:
                      responses:
                        "200":
                          description: ok
                          content:
                            application/json:
                              schema:
                                allOf:
                                  - $ref: "#/components/schemas/Base"
                                  - type: object
                                    required: [extra]
                                    properties:
                                      extra: { type: string }
                components:
                  schemas:
                    Base:
                      type: object
                      required: [id]
                      properties:
                        id: { type: string }
                """);
        List<OpenApiModel.Flat> flat = OpenApiModel.flatten(m.operations().get(0).successResponse().orElseThrow().schema());
        assertThat(flat.stream().map(OpenApiModel.Flat::path)).containsExactly("id", "extra");
        assertThat(flat).allMatch(OpenApiModel.Flat::required);
        assertThat(flat.get(0).pointer()).isEqualTo("/components/schemas/Base/properties/id");
    }

    @Test
    void selfReferencesAreCutInsteadOfLooping() {
        OpenApiModel m = yaml("""
                openapi: 3.0.0
                paths:
                  /tree:
                    get:
                      responses:
                        "200":
                          description: ok
                          content:
                            application/json:
                              schema:
                                $ref: "#/components/schemas/Node"
                components:
                  schemas:
                    Node:
                      type: object
                      properties:
                        name: { type: string }
                        child:
                          $ref: "#/components/schemas/Node"
                """);
        List<OpenApiModel.Flat> flat = OpenApiModel.flatten(m.operations().get(0).successResponse().orElseThrow().schema());
        assertThat(flat.stream().map(OpenApiModel.Flat::path)).containsExactly("name", "child");
        assertThat(flat.get(1).leaf()).isTrue();
        assertThat(flat.get(1).schema().recursive()).isTrue();
    }

    @Test
    void readsSwagger2() {
        OpenApiModel m = yaml("""
                swagger: "2.0"
                paths:
                  /pets/{id}:
                    parameters:
                      - { name: id, in: path, required: true, type: string }
                    get:
                      operationId: getPet
                      responses:
                        "200":
                          description: ok
                          schema:
                            $ref: "#/definitions/Pet"
                        default:
                          $ref: "#/responses/Oops"
                definitions:
                  Pet:
                    type: object
                    required: [name]
                    properties:
                      name: { type: string }
                      tag: { type: string, enum: [a, b] }
                responses:
                  Oops:
                    description: error
                """);
        assertThat(m.isSwagger2()).isTrue();
        OpenApiModel.Operation op = m.operations().get(0);
        assertThat(op.parameters()).extracting(OpenApiModel.Parameter::name).containsExactly("id");
        assertThat(op.responses().get("default").description()).isEqualTo("error");
        List<OpenApiModel.Flat> flat = OpenApiModel.flatten(op.successResponse().orElseThrow().schema());
        assertThat(flat.stream().map(OpenApiModel.Flat::path)).containsExactly("name", "tag");
        assertThat(flat.get(1).valueEnum()).containsExactly("a", "b");
        assertThat(flat.get(0).pointer()).isEqualTo("/definitions/Pet/properties/name");
    }

    @Test
    void problemsNameWhatIsWrong() {
        assertThat(OpenApiModel.problems(Json.parseYaml("openapi: 3.0.3\npaths: {}\n"))).isEmpty();
        assertThat(OpenApiModel.problems(Json.parseYaml("openapi: 3.1\npaths: {}\n"))).isEmpty();
        assertThat(OpenApiModel.problems(Json.parseYaml("swagger: 2.0\npaths: {}\n"))).isEmpty();
        assertThat(OpenApiModel.problems(Json.parseYaml("info: {}\n"))).anyMatch(p -> p.contains("neither"))
                .anyMatch(p -> p.contains("paths"));
        assertThat(OpenApiModel.problems(Json.parseYaml("openapi: 2.5\npaths: {}\n"))).anyMatch(p -> p.contains("not 3.0 or 3.1"));
        assertThat(OpenApiModel.problems(Json.parseYaml("swagger: 1.2\npaths: {}\n"))).anyMatch(p -> p.contains("not 2.0"));
        assertThat(OpenApiModel.problems(Json.parseYaml("- a\n- b\n"))).anyMatch(p -> p.contains("not an object"));
        assertThat(OpenApiModel.problems(Json.parseYaml("openapi: 3.0.0\npaths: []\n"))).anyMatch(p -> p.contains("paths"));
        assertThatThrownBy(() -> OpenApiModel.parse(Json.parseYaml("hello: world\n")))
                .isInstanceOfSatisfying(AisdlcException.class, e -> assertThat(e.exitCode()).isEqualTo(2));
    }

    @Test
    void brokenReferencesAreReported() {
        assertThatThrownBy(() -> yaml("""
                openapi: 3.0.0
                paths:
                  /a:
                    get:
                      responses:
                        "200":
                          description: ok
                          content:
                            application/json:
                              schema:
                                $ref: "#/components/schemas/Nope"
                """)).isInstanceOf(AisdlcException.class).hasMessageContaining("points to nothing");
    }

    @Test
    void escapeFollowsJsonPointerRules() {
        assertThat(OpenApiModel.escape("/a~b")).isEqualTo("~1a~0b");
    }
}
