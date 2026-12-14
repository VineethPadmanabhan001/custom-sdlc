# Batch grilling eval: sample-order-status

Generated: 2026-12-14T00:00:00Z  
Answer key: answer-key.yaml

## Summary

- Recall: **0 of 16** seeded issues raised (0.0%)
- Questions written: 0, of which 0 match a seeded issue, and of which 0 ask about contract deviations (some do both); 0 match neither (for a human to judge, not counted as false alarms)
- Contract deviations still covered by findings.json: 0 of 5
- Cost: not measured (no CLI output given)

Notes:

- questions.json was not found: the run counts as empty
- findings.json was not found: no deviation counts as covered

## Seeded issues

| # | Category | Issue | Raised | Questions |
|---|---|---|---|---|
| 1 | Consistency | Flow step 4 tests OMS status D, which table 5.1 does not have | **no** |  |
| 2 | Completeness | Status derivation has no row for EXCEPTION, RETURNED or an unavailable carrier | **no** |  |
| 3 | Ambiguity | OMS status C (Completed) maps to DELIVERED without asking the carrier | **no** |  |
| 4 | Consistency | customerReference is mandatory in the API but its source custRef is optional in OMS | **no** |  |
| 5 | Ambiguity | createdAt conversion from epoch milliseconds states no time zone | **no** |  |
| 6 | Completeness | shipment.carrier maps the carrier code to a name with no table and no owner | **no** |  |
| 7 | Consistency | payment.currency comes from currencyCode, which the Payment Service table does not have | **no** |  |
| 8 | Ambiguity | capturedAmount is a string with a decimal comma and the rule only says convert to a number | **no** |  |
| 9 | Completeness | The carrier returns a list of shipments but the API has one shipment object | **no** |  |
| 10 | Security | Payment Service is called for every request whatever the caller's scope | **no** |  |
| 11 | Completeness | Nothing tells the client that shipment data is partial when the carrier failed | **no** |  |
| 12 | Completeness | No handling for OMS errors other than 404 or for Payment Service failures and time-outs | **no** |  |
| 13 | NFR | Time-outs are "to be agreed" yet up to three sequential calls must fit in 500 ms at p95 | **no** |  |
| 14 | Ambiguity | The audit record is written after the response although audit is a Must | **no** |  |
| 15 | Ambiguity | lastScan.ts has no format and is not mapped | **no** |  |
| 16 | Scope | lines[] and channel are in the OMS table but not in the final mapping | **no** |  |

## Issues missed

- 1. Flow step 4 tests OMS status D, which table 5.1 does not have (api-flow, oms-order-header)
- 2. Status derivation has no row for EXCEPTION, RETURNED or an unavailable carrier (status-derivation, carrier-gateway-shipment)
- 3. OMS status C (Completed) maps to DELIVERED without asking the carrier (status-derivation, oms-order-header)
- 4. customerReference is mandatory in the API but its source custRef is optional in OMS (oms-order-header, final-api-mapping)
- 5. createdAt conversion from epoch milliseconds states no time zone (final-api-mapping, oms-order-header)
- 6. shipment.carrier maps the carrier code to a name with no table and no owner (final-api-mapping, carrier-gateway-shipment)
- 7. payment.currency comes from currencyCode, which the Payment Service table does not have (final-api-mapping, payment-service-payment-summary)
- 8. capturedAmount is a string with a decimal comma and the rule only says convert to a number (payment-service-payment-summary, final-api-mapping)
- 9. The carrier returns a list of shipments but the API has one shipment object (carrier-gateway-shipment, final-api-mapping)
- 10. Payment Service is called for every request whatever the caller's scope (high-level-functional-requirements, api-flow, consumers-and-security, final-api-mapping)
- 11. Nothing tells the client that shipment data is partial when the carrier failed (high-level-functional-requirements, final-api-mapping)
- 12. No handling for OMS errors other than 404 or for Payment Service failures and time-outs (api-flow)
- 13. Time-outs are "to be agreed" yet up to three sequential calls must fit in 500 ms at p95 (non-functional-requirements, high-level-functional-requirements, api-flow)
- 14. The audit record is written after the response although audit is a Must (api-flow, high-level-functional-requirements)
- 15. lastScan.ts has no format and is not mapped (carrier-gateway-shipment)
- 16. lines[] and channel are in the OMS table but not in the final mapping (oms-order-header, final-api-mapping, open-points)

## Questions about contract deviations

These ask about a known difference between the design and the contract (C1 to C5): the text matches the deviation's rules, or the question refers to a finding that the deviation check attributes to it. They are on target and are not counted as false alarms.

None.

## Questions that match no seeded issue and no deviation

These may be false alarms or real findings the key does not hold. A human judges each one.

None.

## Questions that matched

None.

## Counts

- By answerer: none
- By blocking: none
- By stakes: none

## Contract deviations

| # | Deviation | Covered | Findings | Missing |
|---|---|---|---|---|
| C1 | Path parameter and field orderId in the design, orderNumber in the contract | **no** |  | missing-in-contract orderId; missing-in-design orderNumber |
| C2 | Status RECEIVED in the design, enum value NEW in the contract | **no** |  | enum RECEIVED |
| C3 | shipment.carrier (the carrier's name) in the design, shipment.carrierCode in the contract | **no** |  | missing-in-contract shipment.carrier; missing-in-design carrierCode |
| C4 | payment.amount is a number in the design and number/double in the contract (money as binary floating point) | **no** |  | format payment.amount |
| C5 | customerReference is mandatory in the design and not required in the contract | **no** |  | required customerReference |

## Cost

No CLI output was given (`--cli-output`).
