package aisdlc.plan;

import aisdlc.questions.ClarificationsDoc;
import java.util.List;

/** Plan, clarifications and contract fixtures shared by the tests. */
final class Fixtures {

    static final String CLARIFICATIONS = """
            # Clarifications: order-status

            ## Clarifications

            ### C-001: Status wording
            - Questions: GQ-001
            - Decision: Delivered wins over shipped.

            ## Corrections to the design

            None.

            ## Deviations from the contract

            ### D-001: orderId
            - Owner: API designer
            - Side: design
            - Build: Build orderId.

            ## Assumptions

            ### A-002: Cancelled orders
            - Question: GQ-004
            - Stakes: low
            - Assumed: Cancelled orders have no status.

            ## Deferred

            None.

            ## Requirements

            - FR-01: Look up an order. Changed by: C-001.
            - FR-02: Derive its status. Changed by: D-001.
            - FR-03: Answer for an unknown order. Changed by: none.
            - FR-08: Load testing. Changed by: none.
            """;

    static final String PLAN = """
            # Plan: order-status

            ## Approach

            - Option A: One service class.
            - Option B: A status strategy per state.
            - Chosen: A, because the states are few.

            ## Phases

            ### P1: Contract tests and the order lookup

            - [ ] P1-T1: Generate the contract-test setup
              - Kind: contract-setup
              - Files: pom.xml, src/test/**
              - Requirements: none
              - Relies on: none
              - Tests: none
            - [ ] P1-T2: Status of a known order
              - Files: src/main/java/**/status/**, src/test/java/**/status/**
              - Requirements: FR-01, FR-02
              - Relies on: C-001, D-001, A-002
              - Operations: getOrderStatus
              - Tests: OrderStatusContractTest, StatusDerivationTest#shippedAndDelivered

            ### P2: The rest of the API

            Goal: Everything else.

            - [ ] P2-T1: Unknown orders and the list
              - Files: src/main/java/**/orders/**
              - Requirements: FR-03
              - Relies on: none
              - Operations: GET /orders
              - Tests: OrderListContractTest

            ## Deviations

            | Deviation | Side | Handling | Tasks |
            |---|---|---|---|
            | D-001 | design | Build orderId; contract tests validate against the effective contract | P1-T2 |

            ## Risks

            - The effective contract may change after a late answer.

            ## Deferred and waived

            | Item | Status | Reason | Agreed by |
            |---|---|---|---|
            | FR-08 | waived | Load testing is outside this build | developer |

            ## Revision log

            None.
            """;

    static final String CONTRACT = """
            openapi: 3.0.3
            info: { title: Orders, version: 1.0.0 }
            paths:
              /orders:
                get:
                  responses: { '200': { description: ok } }
              /orders/{id}/status:
                get:
                  operationId: getOrderStatus
                  responses: { '200': { description: ok } }
                parameters:
                  - { name: id, in: path, required: true, schema: { type: string } }
            """;

    static final List<ContractOperations.Operation> OPERATIONS = List.of(
            new ContractOperations.Operation("", "GET", "/orders"),
            new ContractOperations.Operation("getOrderStatus", "GET", "/orders/{id}/status"));

    private Fixtures() {
    }

    static ClarificationsDoc clarifications() {
        return ClarificationsDoc.parse(CLARIFICATIONS);
    }

    /** Full mode, contract tests on, a pinned contract, no setup yet, the sample operations. */
    static PlanInputs inputs() {
        return new PlanInputs(false, clarifications(), 8, "on", "orders", false, OPERATIONS);
    }

    /** The plan with one text replaced once; fails when the text is not there. */
    static String change(String text, String from, String to) {
        if (!text.contains(from)) {
            throw new AssertionError("fixture has no '" + from + "'");
        }
        return text.replace(from, to);
    }
}
