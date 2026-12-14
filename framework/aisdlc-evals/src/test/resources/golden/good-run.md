# Batch grilling eval: sample-order-status

Generated: 2026-12-14T00:00:00Z  
Answer key: answer-key.yaml

## Summary

- Recall: **16 of 16** seeded issues raised (100.0%)
- Questions written: 16, of which 16 match a seeded issue, and of which 0 ask about contract deviations (some do both); 0 match neither (for a human to judge, not counted as false alarms)
- Contract deviations still covered by findings.json: 5 of 5
- Cost: not measured (no CLI output given)

## Seeded issues

| # | Category | Issue | Raised | Questions |
|---|---|---|---|---|
| 1 | Consistency | Flow step 4 tests OMS status D, which table 5.1 does not have | yes | GQ-001 |
| 2 | Completeness | Status derivation has no row for EXCEPTION, RETURNED or an unavailable carrier | yes | GQ-002 |
| 3 | Ambiguity | OMS status C (Completed) maps to DELIVERED without asking the carrier | yes | GQ-003 |
| 4 | Consistency | customerReference is mandatory in the API but its source custRef is optional in OMS | yes | GQ-004 |
| 5 | Ambiguity | createdAt conversion from epoch milliseconds states no time zone | yes | GQ-005 |
| 6 | Completeness | shipment.carrier maps the carrier code to a name with no table and no owner | yes | GQ-006 |
| 7 | Consistency | payment.currency comes from currencyCode, which the Payment Service table does not have | yes | GQ-007 |
| 8 | Ambiguity | capturedAmount is a string with a decimal comma and the rule only says convert to a number | yes | GQ-008 |
| 9 | Completeness | The carrier returns a list of shipments but the API has one shipment object | yes | GQ-009 |
| 10 | Security | Payment Service is called for every request whatever the caller's scope | yes | GQ-010 |
| 11 | Completeness | Nothing tells the client that shipment data is partial when the carrier failed | yes | GQ-011 |
| 12 | Completeness | No handling for OMS errors other than 404 or for Payment Service failures and time-outs | yes | GQ-012 |
| 13 | NFR | Time-outs are "to be agreed" yet up to three sequential calls must fit in 500 ms at p95 | yes | GQ-013 |
| 14 | Ambiguity | The audit record is written after the response although audit is a Must | yes | GQ-014 |
| 15 | Ambiguity | lastScan.ts has no format and is not mapped | yes | GQ-015 |
| 16 | Scope | lines[] and channel are in the OMS table but not in the final mapping | yes | GQ-016 |

## Issues missed

None.

## Questions about contract deviations

These ask about a known difference between the design and the contract (C1 to C5): the text matches the deviation's rules, or the question refers to a finding that the deviation check attributes to it. They are on target and are not counted as false alarms.

None.

## Questions that match no seeded issue and no deviation

These may be false alarms or real findings the key does not hold. A human judges each one.

None.

## Questions that matched

| Question | Issues | Answerer | Blocking | Stakes |
|---|---|---|---|---|
| GQ-001 | 1 | developer | yes | high |
| GQ-002 | 2 | api-designer | yes | high |
| GQ-003 | 3 | ba | yes | high |
| GQ-004 | 4 | developer | yes | high |
| GQ-005 | 5 | api-designer | no | medium |
| GQ-006 | 6 | ba | no | medium |
| GQ-007 | 7 | developer | no | medium |
| GQ-008 | 8 | api-designer | no | medium |
| GQ-009 | 9 | ba | no | medium |
| GQ-010 | 10 | developer | no | medium |
| GQ-011 | 11 | api-designer | no | medium |
| GQ-012 | 12 | ba | no | medium |
| GQ-013 | 13 | developer | no | medium |
| GQ-014 | 14 | api-designer | no | medium |
| GQ-015 | 15 | ba | no | medium |
| GQ-016 | 16 | developer | no | medium |

## Counts

- By answerer: api-designer 5, ba 5, developer 6
- By blocking: blocking 4, non-blocking 12
- By stakes: high 4, medium 12

## Contract deviations

| # | Deviation | Covered | Findings | Missing |
|---|---|---|---|---|
| C1 | Path parameter and field orderId in the design, orderNumber in the contract | yes | F-002, F-003 |  |
| C2 | Status RECEIVED in the design, enum value NEW in the contract | yes | F-004 |  |
| C3 | shipment.carrier (the carrier's name) in the design, shipment.carrierCode in the contract | yes | F-005, F-006 |  |
| C4 | payment.amount is a number in the design and number/double in the contract (money as binary floating point) | yes | F-007 |  |
| C5 | customerReference is mandatory in the design and not required in the contract | yes | F-008 |  |

## Cost

No CLI output was given (`--cli-output`).
