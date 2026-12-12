# Return Request API: Solution Design

| Field | Value |
|---|---|
| Document status | Draft for review |
| Version | 0.4 |
| Author | Solution Architect (sample) |
| Last updated | 2026-12-08 |
| API contract | returns-api.yaml in the API contracts repository |

## 1. Purpose and scope

The Return Request API lets the mobile app and the customer service portal submit a return for one or more lines of a delivered order. Today a customer phones service, and an agent keys the return into three systems by hand; this API replaces that work.

In scope: creating a return, and reading a created return back by its ID (same body, described in the contract only). Out of scope: exchanges, refunds to any payment method other than the original one, and tracking a return after it was created.

## 2. High-level functional requirements

| ID | Requirement | Priority |
|---|---|---|
| FR-01 | The API creates one return for one or more lines of a single delivered order, identified by its order ID. | Must |
| FR-02 | A line can be returned only if it was delivered no more than 30 days ago. | Must |
| FR-03 | The quantity returned on a line must not exceed the quantity delivered less the quantity already returned. | Must |
| FR-04 | The API asks the warehouse returns service for a return authorisation and passes the return label to the caller. | Must |
| FR-05 | The API asks the refund service for a refund of the accepted lines. The refund is paid out after the goods are received. | Must |
| FR-06 | Submitting the same request twice must not create two returns. | Must |
| FR-07 | A customer can return only lines of their own orders. A customer service agent can return lines of any customer's order. | Must |
| FR-08 | If any requested line is not returnable, the API rejects the whole request and creates nothing. | Must |
| FR-09 | The response tells the caller the outcome of each requested line. | Should |

## 3. Consumers and security

- Consumers: the mobile app (through the API gateway) and the customer service portal.
- Authentication: OAuth 2.0. The API validates the JWT bearer token.
- Scopes: `returns.create` is required for every call. The portal's token also carries `returns.create.any`.

## 4. API flow

![Figure 1: Return Request API flow](return-flow.png)

1. The client calls `POST /v1/returns` with a bearer token and a JSON body (table 6.1).
2. The API validates the JWT and checks for the `returns.create` scope.
3. The API calls Order Hub `GET /orderhub/v3/orders/{orderRef}` with the order ID from the body, to get the order header and lines.
4. For each requested line the API checks that the line exists, that its `deliveredDate` is within the return window (FR-02), and that the quantity is available (FR-03).
5. The API marks each line ACCEPTED or REJECTED, with a reason for a rejected line. If no line is accepted, the API returns 422 Unprocessable Entity.
6. The API computes the refund amount of the accepted lines from quantity, `unitPrice` and `taxRate`, and converts it to minor units.
7. The API calls the Warehouse Returns Service `POST /wrs/v1/return-authorisations` with the accepted lines (table 5.2).
8. The API calls the Refund Service `POST /refunds/v2/refund-requests` with the return authorisation number and the amount (table 5.3).
9. The API logs the request body and the responses of steps 3, 7 and 8 at INFO level, for support.
10. The API maps the results as described in sections 5 and 6 and returns 201 Created.

Error handling:

- Order Hub returns 404: the API returns 404 Not Found.
- The Warehouse Returns Service rejects the authorisation: the API returns 422 Unprocessable Entity.

## 5. Integration mappings

### 5.1 Order Hub: order and lines

Source: Order Hub `GET /orderhub/v3/orders/{orderRef}`.

| Order Hub field | Type | Mandatory | Description |
|---|---|---|---|
| orderRef | string(12) | Yes | Order reference |
| customerId | string(10) | Yes | Customer who placed the order |
| currency | string(3) | Yes | ISO 4217 currency code |
| lines[].lineNo | int | Yes | Line number within the order |
| lines[].sku | string | Yes | Product SKU |
| lines[].qtyDelivered | int | Yes | Quantity delivered to the customer |
| lines[].deliveredDate | string (yyyyMMdd) | No | Delivery date; absent while the line is not delivered |
| lines[].unitPrice | decimal(10,2) | Yes | Unit price, excluding tax |
| lines[].taxRate | decimal(5,2) | Yes | Tax rate in percent |

### 5.2 Warehouse Returns Service: return authorisation

Source: Warehouse Returns Service `POST /wrs/v1/return-authorisations`.

| WRS field | Direction | Type | Mandatory | Description |
|---|---|---|---|---|
| orderRef | Request | string(12) | Yes | Order reference |
| items[].lineNo | Request | int | Yes | Order line number |
| items[].qty | Request | int | Yes | Quantity to return |
| items[].reason | Request | string | Yes | DAMAGED, WRONG_ITEM, NOT_AS_DESCRIBED or OTHER |
| note | Request | string(200) | No | Free text for the warehouse staff |
| rmaNo | Response | string(14) | Yes | Return authorisation number |
| labelUrl | Response | string | Yes | Link to the printable return label, which shows the customer's address |

### 5.3 Refund Service: refund request

Source: Refund Service `POST /refunds/v2/refund-requests`.

| Refund field | Direction | Type | Mandatory | Description |
|---|---|---|---|---|
| returnRef | Request | string(14) | Yes | Return authorisation number (rmaNo) |
| orderRef | Request | string(12) | Yes | Order reference |
| amountMinor | Request | long | Yes | Amount to refund, in minor units of the currency |
| currency | Request | string(3) | Yes | ISO 4217 currency code |
| method | Request | string | Yes | ORIGINAL_PAYMENT or STORE_CREDIT |
| refundId | Response | string | Yes | Refund identifier |
| state | Response | string | Yes | PENDING_RECEIPT (held until the goods arrive) or APPROVED |
| settlementDays | Response | int | No | Working days from approval until the money reaches the customer |

## 6. Final API mapping

### 6.1 Request

Request body of `POST /v1/returns`.

| Request field | Type | Mandatory | Target | Rule |
|---|---|---|---|---|
| orderId | string | Yes | Order Hub orderRef; WRS orderRef | Copy |
| lines[].lineNo | integer | Yes | WRS items[].lineNo | Copy |
| lines[].quantity | integer | Yes | WRS items[].qty | Copy |
| lines[].reason | enum | Yes | WRS items[].reason | DAMAGED, WRONG_ITEM, NOT_AS_DESCRIBED, CHANGED_MIND or OTHER |
| comment | string | No | WRS note | Copy |
| refundMethod | enum | No | Refund method | ORIGINAL_PAYMENT (default) or STORE_CREDIT |

### 6.2 Response

Response of `POST /v1/returns`, status 201. The body is the same as the response of `GET /v1/returns/{returnId}`, status 200.

| API field | Type | Mandatory | Source | Rule |
|---|---|---|---|---|
| returnId | string | Yes | WRS rmaNo | Copy |
| orderId | string | Yes | Order Hub orderRef | Copy |
| status | enum | Yes | Derived | AUTHORISED when every requested line was accepted, PARTIALLY_AUTHORISED when some were rejected |
| createdAt | string (date-time) | Yes | API | Time the API accepted the request, ISO-8601 in UTC |
| lines[].lineNo | integer | Yes | Request lines[].lineNo | Copy |
| lines[].quantity | integer | Yes | Request lines[].quantity | Copy |
| lines[].outcome | enum | Yes | Derived | ACCEPTED or REJECTED (step 5) |
| lines[].rejectionReason | enum | No | Derived | NOT_DELIVERED, WINDOW_EXPIRED or QUANTITY_EXCEEDED; only for a rejected line |
| label.url | string (uri) | Yes | WRS labelUrl | Copy |
| refund.refundId | string | No | Refund refundId | Copy |
| refund.state | enum | No | Refund state | Copy: PENDING_RECEIPT or APPROVED |
| refund.amountMinor | integer (int64) | No | Refund request amountMinor | Copy |
| refund.currency | string | No | Order Hub currency | Copy |
| refund.expectedBy | string (date) | No | Refund settlementDays | Today plus settlementDays working days |

## 7. Non-functional requirements

- Availability: 99.95% per month. The back-end systems publish these targets: Order Hub 99.95%, Warehouse Returns Service 99.5%, Refund Service 99.9%.
- Performance: 1.5 seconds at the 95th percentile.
- Timeouts: 2 seconds for each back-end call, no retries.
- Logging: no personal data in application logs.

## 8. Open points

- Confirm how long return records are kept.
