package aisdlc.contract;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Json;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The comparison rules on small documents, apart from the sample. */
class ContractComparerTest {

    private static DesignFields.Field field(String path, String type, boolean mandatory, String... enums) {
        String[] t = DesignFields.parseType(type);
        return new DesignFields.Field("final-api-mapping", path, path, type, t[0], t[1], mandatory, "", "", List.of(enums),
                "API field " + path);
    }

    private static List<Finding> compare(String schemaYaml, DesignFields.Field... fields) {
        OpenApiModel m = OpenApiModel.parse(Json.parseYaml("""
                openapi: 3.0.0
                paths:
                  /things/{id}:
                    get:
                      responses:
                        "200":
                          description: ok
                          content:
                            application/json:
                              schema:
                """ + schemaYaml.indent(16)));
        OpenApiModel.Operation op = m.operations().get(0);
        return ContractComparer.compare(new DesignFields.Table("final-api-mapping", List.of(fields), "/things/{id}"), op,
                op.successResponse().orElseThrow());
    }

    @Test
    void identicalSidesGiveNoFindings() {
        assertThat(compare("""
                type: object
                required: [id]
                properties:
                  id: { type: string }
                  count: { type: integer }
                  when: { type: string, format: date-time }
                  kind: { type: string, enum: [A, B] }
                """, field("id", "string", true), field("count", "integer", false), field("when", "string (date-time)", false),
                field("kind", "enum", false, "A", "B"))).isEmpty();
    }

    @Test
    void typeDiffersBetweenNumberAndInteger() {
        List<Finding> f = compare("type: object\nproperties:\n  count: { type: integer }\n", field("count", "number", false));
        assertThat(f).singleElement().satisfies(x -> {
            assertThat(x.kind).isEqualTo("type");
            assertThat(x.message).contains("number in the design").contains("integer in the contract");
            assertThat(x.contract.pointer).isEqualTo("/paths/~1things~1{id}/get/responses/200/content/application~1json/schema/properties/count");
        });
    }

    @Test
    void formatDiffersWhenTheDesignNamesOne() {
        List<Finding> f = compare("type: object\nproperties:\n  d: { type: string }\n", field("d", "string (date)", false));
        assertThat(f).singleElement().satisfies(x -> {
            assertThat(x.kind).isEqualTo("format");
            assertThat(x.message).contains("format date in the design but no format in the contract");
        });
    }

    @Test
    void mandatoryAgainstRequiredBothWays() {
        List<Finding> f = compare("type: object\nrequired: [b]\nproperties:\n  a: { type: string }\n  b: { type: string }\n",
                field("a", "string", true), field("b", "string", false));
        assertThat(f).extracting(x -> x.kind + ":" + x.design.rowKey).containsExactly("required:a", "required:b");
        assertThat(f.get(0).message).contains("mandatory in the design but not");
        assertThat(f.get(1).message).contains("optional in the design but required in the contract");
    }

    @Test
    void enumValuesDifferOrAreMissingFromTheContract() {
        List<Finding> f = compare("type: object\nproperties:\n  a: { type: string, enum: [X, Y] }\n  b: { type: string }\n  c: { type: string, enum: [P, Q] }\n",
                field("a", "enum", false, "X", "Z"), field("b", "enum", false, "M", "N"), field("c", "enum", false, "Q", "P"));
        assertThat(f).hasSize(2);
        assertThat(f.get(0).message).contains("Only in the design: Z").contains("Only in the contract: Y");
        assertThat(f.get(1).message).contains("M, N").contains("lists no enum");
    }

    @Test
    void anIntegerMoneyFieldIsNotFlagged() {
        assertThat(compare("type: object\nproperties:\n  totalCents: { type: integer }\n", field("totalCents", "integer", false))).isEmpty();
        assertThat(compare("type: object\nproperties:\n  amount: { type: string, pattern: '^[0-9]+\\.[0-9]{2}$' }\n",
                field("amount", "string", false))).isEmpty();
    }

    @Test
    void moneyAsPlainNumberWithoutFormatIsFlagged() {
        List<Finding> f = compare("type: object\nproperties:\n  unitPrice: { type: number }\n", field("unitPrice", "number", false));
        assertThat(f).singleElement().satisfies(x -> assertThat(x.message).contains("money"));
    }

    @Test
    void arrayFieldsMatchWithOrWithoutBrackets() {
        List<Finding> f = compare("""
                type: object
                properties:
                  lines:
                    type: array
                    items:
                      type: object
                      required: [sku]
                      properties:
                        sku: { type: string }
                  tags:
                    type: array
                    items: { type: string }
                """, field("lines[].sku", "string", true), field("tags", "string", false));
        assertThat(f).isEmpty();
    }

    @Test
    void differentPathParameterNamesAreReportedOnce() {
        OpenApiModel m = OpenApiModel.parse(Json.parseYaml("""
                openapi: 3.0.0
                paths:
                  /things/{code}:
                    get:
                      responses:
                        "200":
                          description: ok
                          content:
                            application/json:
                              schema: { type: object, properties: { a: { type: string } } }
                """));
        OpenApiModel.Operation op = m.operations().get(0);
        List<Finding> f = ContractComparer.compare(new DesignFields.Table("c", List.of(field("a", "string", false)), "/things/{id}"),
                op, op.successResponse().orElseThrow());
        assertThat(f).singleElement().satisfies(x -> {
            assertThat(x.kind).isEqualTo("path");
            assertThat(x.design.rowKey).isEqualTo("{id}");
            assertThat(x.contract.pointer).isEqualTo("/paths/~1things~1{code}/get");
        });
    }

    @Test
    void renameHintsNeedAWordInCommonAndIgnoreGenericWords() {
        List<Finding> f = compare("type: object\nproperties:\n  orderId: { type: string }\n", field("userId", "string", false));
        assertThat(f).hasSize(2);
        assertThat(f.get(0).message).doesNotContain("possibly");
        assertThat(f.get(1).message).doesNotContain("possibly");
    }

    /** Two fields of one shared schema have the same place in the contract: each missing field is a difference of its own. */
    @Test
    void missingFieldsOfASharedSchemaAreNotTakenForOne() {
        OpenApiModel m = OpenApiModel.parse(Json.parseYaml("""
                openapi: 3.0.0
                paths:
                  /things:
                    get:
                      responses:
                        "200":
                          description: ok
                          content:
                            application/json:
                              schema:
                                type: object
                                properties:
                                  billing: { $ref: "#/components/schemas/Address" }
                                  shipping: { $ref: "#/components/schemas/Address" }
                components:
                  schemas:
                    Address:
                      type: object
                      properties:
                        street: { type: string }
                """));
        OpenApiModel.Operation op = m.operations().get(0);
        DesignFields.Table design = new DesignFields.Table("final-api-mapping", List.of(), "/things");
        List<Finding> now = ContractComparer.compare(design, op, op.successResponse().orElseThrow());
        assertThat(now).extracting(f -> f.design.text).contains("no row for billing.street", "no row for shipping.street");
        List<Finding> first = FindingsFile.merge(List.of(), now);
        assertThat(first).hasSameSizeAs(now).extracting(f -> f.id).doesNotHaveDuplicates();
        // a later run finds the same ones again, and adds none
        List<Finding> again = FindingsFile.merge(first, ContractComparer.compare(design, op, op.successResponse().orElseThrow()));
        assertThat(again).hasSameSizeAs(first).allSatisfy(f -> assertThat(f.status).isEqualTo(Finding.OPEN));
    }
}
