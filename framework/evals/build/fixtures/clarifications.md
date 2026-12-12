# Clarifications: order-status

This record is the working spec. The build follows it, not the design or the contract, until their owners update them.

## Clarifications

What the answers settled. One item for each.

### C-001: The carrier being down does not fail the call
- Questions: GQ-006
- Chunks: api-flow
- Decision: When the Carrier Gateway times out or is unavailable, the API still returns 200 with the order, and leaves out the whole `shipment` object (FR-06).
- Source: developer, in chat.

### C-002: A completed order is delivered
- Questions: GQ-007
- Chunks: status-derivation
- Decision: OMS status `C` gives API status `DELIVERED` without a call to the Carrier Gateway, as table 5.2 says. OMS status `S` with carrier status `EXCEPTION` or `RETURNED` is not covered by the table; the API keeps `SHIPPED` for it.
- Source: developer, in chat.

## Corrections to the design

Where the design text is wrong. A note for the design's owner.

None.

## Deviations from the contract

Where the design and the contract disagree. Each one has an owner and the side the answer chose.

### D-001: Field orderId; the contract has orderNumber
- Findings: {{F:C1}}
- Questions: GQ-001
- Owner: API designers
- Side: design
- Build: The API uses `orderId` in the path and in the response. The contract tests validate against the effective contract, which has the rename.
- Contract says: `orderNumber`, in the path `/v1/orders/{orderNumber}/status` and in the response.
- Design says: `orderId`, in the path and in the response.

### D-002: Status NEW, not RECEIVED
- Findings: {{F:C2}}
- Questions: GQ-002
- Owner: API designers
- Side: contract
- Build: The API returns `NEW` for an order that OMS has as `N`. The contract is right; the design's `RECEIVED` is wrong.
- Contract says: the status values are NEW, PROCESSING, SHIPPED, DELIVERED and CANCELLED.
- Design says: `RECEIVED` for OMS status `N` (table 5.2).

### D-003: shipment.carrierCode, not shipment.carrier
- Findings: {{F:C3}}
- Questions: GQ-003
- Owner: BA
- Side: contract
- Build: The API returns the carrier's code in `shipment.carrierCode`, as the contract says. It does not map the code to a name.
- Contract says: `shipment.carrierCode`.
- Design says: `shipment.carrier`, the carrier's name.

### D-004: payment.amount as a number
- Findings: {{F:C4}}
- Questions: GQ-004
- Owner: API designers
- Side: assumption
- Build: Until the API designers answer, the API follows the contract: `payment.amount` is a JSON number, converted from the Payment Service's decimal text with `BigDecimal` and never through `double` arithmetic.
- Contract says: `number`, format `double`.
- Design says: a number, converted from the text "125,50".

### D-005: customerReference is mandatory
- Findings: {{F:C5}}
- Questions: GQ-005
- Owner: API designers
- Side: design
- Build: The response always carries `customerReference`. The contract tests validate against the effective contract, where the field is required.
- Contract says: `customerReference` is optional.
- Design says: `customerReference` is mandatory (OMS `custRef`).

## Assumptions

Recommended answers carried while the real answer is awaited.

### A-001: The timeouts of the back-end calls
- Question: GQ-008
- Stakes: medium
- Assumed: 2 seconds for OMS and the Payment Service, 1 second for the Carrier Gateway; no retries.
- Answerer: developer

## Deferred

What is left out on purpose.

### X-001: Order lines in the response
- Questions: GQ-009
- Reason: The design lists it as an open point, and the contract has no lines.
- Revisit: When the BA decides.

### X-002: The 500 ms response time
- Questions: GQ-010
- Reason: No load test is part of this build.
- Revisit: At the performance test of the release.

## Requirements

One line for each requirement ID in the design.

- FR-01: The API returns the consolidated status of one order, found by its order ID. Changed by: D-001, D-002.
- FR-02: The status comes from the OMS status and, for a shipped order, the carrier's status. Changed by: C-002, D-002.
- FR-03: An unknown order gives 404 Not Found. Changed by: none.
- FR-04: Shipment details appear only once the order has shipped. Changed by: D-003.
- FR-05: Payment details appear only for callers with the scope orders.payment.read. Changed by: D-004.
- FR-06: A carrier outage leaves out the shipment details and not the order. Changed by: C-001, A-001.
- FR-07: Every request is audit-logged with the client ID and the order ID. Changed by: none.
- FR-08: The API answers within 500 ms at the 95th percentile. Changed by: X-002.
