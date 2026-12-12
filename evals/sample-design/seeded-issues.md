# Seeded issues: sample Order Status API design

Answer key for `docs/sample-design/order-status-api-design.md` (and its .docx) and the stand-in contract `docs/sample-design/contract/orders-api.yaml`.

**Keep this file out of the agent's reach.** When the grilling step is evaluated, run it in a workspace that contains the design and the contract but not this folder. A grilling run is scored by how many of these issues it raises as questions or findings, and by how many false alarms it raises.

The design is meant to look normal. Its gaps are the kind a real review finds: tables that disagree with each other, rules with no owner, and quiet differences from the contract.

## Issues the grilling step should raise

| # | Where | Category | The issue | A good grilling question |
|---|---|---|---|---|
| 1 | Flow step 4; table 5.1 | Consistency | Step 4 tests for OMS status `D` (delivered), but table 5.1 has no `D`: its codes are N, P, S, C, X. | Does OMS ever return `D`, or should step 4 test only `S`? |
| 2 | Table 5.2 | Completeness | Carrier statuses EXCEPTION and RETURNED (table 5.3) have no row in the status derivation, and neither has OMS `S` with the carrier unavailable (FR-06). | What status does the API return for `S` + EXCEPTION, `S` + RETURNED, and `S` when the carrier call fails? |
| 3 | Table 5.2 | Ambiguity | OMS `C` (Completed) maps to DELIVERED without asking the carrier. Completed may mean invoiced, not delivered. | Does `C` mean delivered, or should the carrier status decide? |
| 4 | Tables 5.1 and 6 | Consistency | `customerReference` is mandatory in the API (table 6), but its source `custRef` is optional in OMS (table 5.1). | What does the API return when `custRef` is empty: omit the field, return null, or fail? |
| 5 | Table 6, createdAt | Ambiguity | Epoch milliseconds to ISO-8601, with no time zone or offset stated. | UTC with `Z`, or a local offset? |
| 6 | Table 6, shipment.carrier | Completeness | "Map the code to the carrier's name" has no code-to-name table and no owner. | Where is the carrier code list, and what happens with an unknown code? |
| 7 | Tables 5.4 and 6 | Consistency | `payment.currency` comes from `currencyCode`, which is not in the Payment Service table (5.4). | Does the Payment Service return a currency? If not, where does it come from? |
| 8 | Table 5.4; table 6 | Ambiguity | `capturedAmount` is a string with a decimal comma ("125,50"); the rule just says "convert to a number". | What is the locale and precision, and what happens if the amount cannot be parsed? |
| 9 | Table 5.3 | Completeness | The carrier returns a list of shipments, but the API has one `shipment` object. | Can an order have several shipments? If so, which one is returned, or should `shipment` become a list? |
| 10 | FR-05; flow step 5 | Security | Step 5 calls the Payment Service for every request, whatever the caller's scope. Table 6 does not say what happens without `orders.payment.read`. | Should the API skip the payment call without the scope, and omit `payment` from the response? |
| 11 | FR-06; table 6 | Completeness | When shipment details are left out because the carrier failed, nothing in the response tells the client the data is partial. | How does the client tell "not shipped yet" from "carrier unavailable"? |
| 12 | Flow, error handling | Completeness | No handling for OMS errors other than 404, or for Payment Service failures and time-outs. | What does the API return when OMS returns 5xx or the Payment Service fails? |
| 13 | Section 7; FR-08 | NFR | Timeouts are "to be agreed", yet up to three sequential calls must fit in 500 ms at p95. | What are the time-outs per call, and can the carrier and payment calls run in parallel? |
| 14 | Flow steps 6 and 7 | Ambiguity | The audit record is written after the response is returned. Audit is a Must (FR-07). | Must the audit write succeed before the response, and what happens if it fails? |
| 15 | Table 5.3, lastScan.ts | Ambiguity | No format for `lastScan.ts`. It is not mapped either, so this is minor. | Is `lastScan.ts` needed? If so, in what format? |
| 16 | Table 5.1; section 8 | Scope | `lines[]` and `channel` are in the OMS table but not in the final mapping. Section 8 flags lines as an open point; `channel` is not mentioned. | Are lines and channel deliberately left out of the response? |

## Deviations from the contract (go in the clarifications record)

| # | Design | Contract (`orders-api.yaml`) | Note |
|---|---|---|---|
| C1 | Path parameter and field `orderId` | `orderNumber` | Naming deviation. |
| C2 | Status `RECEIVED` (table 5.2) | Enum value `NEW` | The value differs; clients would break. |
| C3 | `shipment.carrier`, the carrier's name | `shipment.carrierCode` | Name versus code. |
| C4 | `payment.amount` is a number | `type: number, format: double` | Money as a binary floating-point number; the contract should use a decimal string or an integer of minor units. |
| C5 | `customerReference` mandatory | Not in the contract's `required` list | Mandatory in the design, optional in the contract. |

## Not issues (should not be raised as defects)

- Out-of-scope items in section 1 (changes, returns, notifications).
- The 401 and 403 responses: in the contract, consistent with section 3.
- FR-08's 500 ms target itself: a stated requirement. Only its feasibility (issue 13) is a question.
