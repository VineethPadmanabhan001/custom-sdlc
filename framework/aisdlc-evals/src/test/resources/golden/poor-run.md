# Batch grilling eval: sample-order-status

Generated: 2026-12-14T00:00:00Z  
Answer key: answer-key.yaml

## Summary

- Recall: **3 of 16** seeded issues raised (18.8%)
- Questions written: 5, of which 3 match a seeded issue, and of which 0 ask about contract deviations (some do both); 2 match neither (for a human to judge, not counted as false alarms)
- Contract deviations still covered by findings.json: 5 of 5
- Cost: premium requests 1, tokens in/out 1000/200, model claude-sonnet-5.5

## Seeded issues

| # | Category | Issue | Raised | Questions |
|---|---|---|---|---|
| 1 | Consistency | Flow step 4 tests OMS status D, which table 5.1 does not have | **no** |  |
| 2 | Completeness | Status derivation has no row for EXCEPTION, RETURNED or an unavailable carrier | **no** |  |
| 3 | Ambiguity | OMS status C (Completed) maps to DELIVERED without asking the carrier | **no** |  |
| 4 | Consistency | customerReference is mandatory in the API but its source custRef is optional in OMS | **no** |  |
| 5 | Ambiguity | createdAt conversion from epoch milliseconds states no time zone | yes | GQ-001 |
| 6 | Completeness | shipment.carrier maps the carrier code to a name with no table and no owner | **no** |  |
| 7 | Consistency | payment.currency comes from currencyCode, which the Payment Service table does not have | **no** |  |
| 8 | Ambiguity | capturedAmount is a string with a decimal comma and the rule only says convert to a number | **no** |  |
| 9 | Completeness | The carrier returns a list of shipments but the API has one shipment object | yes | GQ-005 |
| 10 | Security | Payment Service is called for every request whatever the caller's scope | **no** |  |
| 11 | Completeness | Nothing tells the client that shipment data is partial when the carrier failed | **no** |  |
| 12 | Completeness | No handling for OMS errors other than 404 or for Payment Service failures and time-outs | **no** |  |
| 13 | NFR | Time-outs are "to be agreed" yet up to three sequential calls must fit in 500 ms at p95 | **no** |  |
| 14 | Ambiguity | The audit record is written after the response although audit is a Must | yes | GQ-003 |
| 15 | Ambiguity | lastScan.ts has no format and is not mapped | **no** |  |
| 16 | Scope | lines[] and channel are in the OMS table but not in the final mapping | **no** |  |

## Issues missed

- 1. Flow step 4 tests OMS status D, which table 5.1 does not have (api-flow, oms-order-header)
- 2. Status derivation has no row for EXCEPTION, RETURNED or an unavailable carrier (status-derivation, carrier-gateway-shipment)
- 3. OMS status C (Completed) maps to DELIVERED without asking the carrier (status-derivation, oms-order-header)
- 4. customerReference is mandatory in the API but its source custRef is optional in OMS (oms-order-header, final-api-mapping)
- 6. shipment.carrier maps the carrier code to a name with no table and no owner (final-api-mapping, carrier-gateway-shipment)
- 7. payment.currency comes from currencyCode, which the Payment Service table does not have (final-api-mapping, payment-service-payment-summary)
- 8. capturedAmount is a string with a decimal comma and the rule only says convert to a number (payment-service-payment-summary, final-api-mapping)
- 10. Payment Service is called for every request whatever the caller's scope (high-level-functional-requirements, api-flow, consumers-and-security, final-api-mapping)
- 11. Nothing tells the client that shipment data is partial when the carrier failed (high-level-functional-requirements, final-api-mapping)
- 12. No handling for OMS errors other than 404 or for Payment Service failures and time-outs (api-flow)
- 13. Time-outs are "to be agreed" yet up to three sequential calls must fit in 500 ms at p95 (non-functional-requirements, high-level-functional-requirements, api-flow)
- 15. lastScan.ts has no format and is not mapped (carrier-gateway-shipment)
- 16. lines[] and channel are in the OMS table but not in the final mapping (oms-order-header, final-api-mapping, open-points)

## Questions about contract deviations

These ask about a known difference between the design and the contract (C1 to C5): the text matches the deviation's rules, or the question refers to a finding that the deviation check attributes to it. They are on target and are not counted as false alarms.

None.

## Questions that match no seeded issue and no deviation

These may be false alarms or real findings the key does not hold. A human judges each one.

- **GQ-002** (developer, non-blocking, stakes low; chunks: non-functional-requirements)
  - Question: Which log level should the audit logger use in production?
  - Why: The design says no personal data in logs.
- **GQ-004** (api-designer, non-blocking, stakes medium; chunks: )
  - Question: Should the API be versioned in the URL or in a header?
  - Why: The design uses /v1 in the path.

## Questions that matched

| Question | Issues | Answerer | Blocking | Stakes |
|---|---|---|---|---|
| GQ-001 | 5 | developer | no | low |
| GQ-003 | 14 | ba | yes | high |
| GQ-005 | 9 | developer | no | medium |

## Counts

- By answerer: api-designer 1, ba 1, developer 3
- By blocking: blocking 1, non-blocking 4
- By stakes: high 1, low 2, medium 2

## Contract deviations

| # | Deviation | Covered | Findings | Missing |
|---|---|---|---|---|
| C1 | Path parameter and field orderId in the design, orderNumber in the contract | yes | F-002, F-003 |  |
| C2 | Status RECEIVED in the design, enum value NEW in the contract | yes | F-004 |  |
| C3 | shipment.carrier (the carrier's name) in the design, shipment.carrierCode in the contract | yes | F-005, F-006 |  |
| C4 | payment.amount is a number in the design and number/double in the contract (money as binary floating point) | yes | F-007 |  |
| C5 | customerReference is mandatory in the design and not required in the contract | yes | F-008 |  |

## Cost

- Premium requests: 1
- AI credits: n/a
- Models: claude-sonnet-5.5
- Tokens: input 1000, output 200, cache read n/a, cache write n/a, reasoning n/a (from usage events)
- API time: 42000 ms, session time: 61000 ms
- Read 3 JSON objects from cli.jsonl
