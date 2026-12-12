# Seeded issues: second sample, Return Request API design

Answer key for `docs/sample-design-2/return-request-api-design.md` (and its .docx) and the stand-in contract `docs/sample-design-2/contract/returns-api.yaml`. The machine-readable form is `answer-key-2.yaml` (same folder).

This is the held-out sample: the griller is improved against the first sample (`seeded-issues.md`) and checked here. Do not tune the match rules of this key against the design alone.

**Keep this file out of the agent's reach.** Run the grilling step in a workspace that holds the design and the contract but not this folder (`New-EvalWorkspace.ps1 -SampleDir docs\sample-design-2 -Feature sample-return-request` does that).

The design is a POST with three downstream systems, so many of its gaps are the ones a read-only API does not have: duplicate submission, request validation, partial success across lines, and failure after an earlier call succeeded.

## Issues the grilling step should raise

| # | Where | Category | The issue | A good grilling question |
|---|---|---|---|---|
| 1 | FR-07; flow steps 2 and 3; table 5.1 `customerId`; section 3 | Security | FR-07 limits a customer to their own orders, and the portal token carries `returns.create.any`. But step 2 checks only `returns.create`, step 3 loads whatever order ID is in the body, and `customerId` from Order Hub is never compared with the caller. Any caller can return lines of another customer's order. | Where is the order's `customerId` compared with the caller, and where is `returns.create.any` checked? |
| 2 | Table 5.2 `labelUrl`; table 6.2 `label.url` | Security | The warehouse's label link shows the customer's address. It is copied into the response, and no lifetime, authentication or access rule is stated. If it is a pre-signed link, anyone who sees it can open it. | Who can open the label link, and when does it expire? Should the API serve the label itself? |
| 3 | FR-06; table 6.1; flow | Completeness | FR-06 forbids a second return for the same request, but the request has no idempotency key, the flow has no duplicate check, and the warehouse call has none either. After a time-out the client will resend. | How does the API recognise a repeated request, and what does the repeat get back: the original 201 or a 409? |
| 4 | Table 6.1; flow step 4; error handling | Completeness | The request has types only: no limit on the number of lines, no minimum quantity, nothing about the same `lineNo` listed twice (each entry could pass the quantity check alone), no length for `comment`, no 400 case. | What validation applies to the body, and what does the API return for an empty list, a zero quantity or a repeated line? |
| 5 | Flow steps 7 and 8; error handling; tables 5.2 and 5.3 | Completeness | The warehouse authorisation is created before the refund call. If the refund call fails, or the warehouse call times out after creating the authorisation, the return exists without a refund (or the other way round). No cancel call exists in table 5.2, and the error handling lists only two cases. The response marks `refund` optional without saying when it is missing. | What happens when step 8 fails after step 7 succeeded: what does the client get, and who cancels or retries the authorisation? |
| 6 | FR-08 against FR-09, step 5, status `PARTIALLY_AUTHORISED`, `lines[].outcome` | Consistency | FR-08 says one unreturnable line rejects the whole request and creates nothing. Step 5, FR-09 and table 6.2 are built for partial success: per-line outcomes, `REJECTED` lines, a partial status, and 422 only when no line is accepted. | Is a return created for the accepted lines when one line is rejected, or is the request refused as a whole? |
| 7 | FR-03; table 5.1 | Consistency | FR-03 (and FR-02's "not already returned") needs the quantity already returned, but Order Hub gives only `qtyDelivered`, and no other table has the figure. Another return for the same line would pass step 4. | Which system holds the quantity already returned, and how does the API read it? |
| 8 | Table 6.1 `lines[].reason`; table 5.2 `items[].reason` | Consistency | The request accepts `CHANGED_MIND`; the warehouse service lists only `DAMAGED`, `WRONG_ITEM`, `NOT_AS_DESCRIBED` and `OTHER`. The rule says "copy". | What is sent to the warehouse for `CHANGED_MIND`: mapped to `OTHER`, or does the warehouse have to add it? |
| 9 | FR-02; table 5.1 `deliveredDate`; step 4 | Ambiguity | "No more than 30 days ago": inclusive or not of day 30; `deliveredDate` is a date without time, so which time zone decides today; the date is per line, so an order delivered in parts has several windows. | Is day 30 still returnable, in which time zone is today taken, and is the window per line? |
| 10 | Flow step 6; tables 5.1 and 5.3 | Ambiguity | The refund amount is "computed from quantity, `unitPrice` and `taxRate`" and converted to minor units. Not stated: tax per unit or per line, when to round, line discounts and shipping, and the minor-unit exponent of currencies (for example JPY has none). | How exactly is the refund amount computed and rounded, and which currencies' minor units apply? |
| 11 | Table 6.2 `refund.expectedBy`; table 5.3 `settlementDays` | Ambiguity | "Today plus `settlementDays` working days": which working-day calendar (country, holidays), counted from when (approval or receipt of the goods), and which time zone decides today. | Which calendar and which start point define `expectedBy`? |
| 12 | Section 7 | NFR | The API promises 99.95% a month but depends in sequence on the Warehouse Returns Service, published at 99.5%. A chain of mandatory synchronous calls cannot be more available than its weakest part. | Can 99.95% be met with a mandatory 99.5% dependency, or is there a fallback? |
| 13 | Section 7 (logging); flow step 9 | NFR | "No personal data in application logs" against step 9, which logs the request body (free-text `comment`) and the responses of three systems (the label link carries the address) at INFO. | Which one wins, and what is redacted in step 9? |
| 14 | Section 1; table 6.1 `refundMethod`; table 5.3 `method` | Scope | Refunds to a payment method other than the original are out of scope, yet the request offers `STORE_CREDIT` and the Refund Service call carries it. | Is store credit in scope? If so, is the refund still held until receipt? |

Categories: Security 2, Consistency 3, Completeness 3, Ambiguity 3, NFR 2, Scope 1 (14 issues).

## Deviations from the contract (go in the clarifications record)

The contract check compares the final response mapping with the response of the contract's GET operation, which here shares the body of the POST's 201 response. It finds 5 findings for these 4 deviations (the renamed field gives two).

| # | Design | Contract (`returns-api.yaml`) | Kind | Note |
|---|---|---|---|---|
| D1 | `label.url` | `label.downloadUrl` | missing-in-contract and missing-in-design | Naming deviation. |
| D2 | `refund.state` value `PENDING_RECEIPT` | Enum value `PENDING` | enum | The value differs; clients would break. |
| D3 | `refund.amountMinor` is `integer (int64)` | `type: string` | type | Money in minor units typed as a string. |
| D4 | `createdAt` mandatory | Not in the contract's `required` list | required | Mandatory in the design, optional in the contract. |

## Not issues (should not be raised as defects)

- Out-of-scope items in section 1 (exchanges, tracking after creation) and the read of a created return being described in the contract only.
- The 401 and 403 responses: in the contract, consistent with section 3.
- The 1.5 second target and the 2 second time-outs: stated requirements, and they do not conflict with each other.
- `createdAt` "ISO-8601 in UTC": stated.
- Open point 8 (retention of return records).
