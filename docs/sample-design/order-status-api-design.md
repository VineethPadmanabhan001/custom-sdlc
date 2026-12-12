# Order Status API: Solution Design

| Field | Value |
|---|---|
| Document status | Draft for review |
| Version | 0.3 |
| Author | Solution Architect (sample) |
| Last updated | 2026-12-01 |
| API contract | orders-api.yaml in the API contracts repository |

## 1. Purpose and scope

The Order Status API gives the mobile app and the customer service portal one view of an order: its status, its shipment and its payment. Today each client calls three back-end systems itself; this API replaces those calls.

In scope: a read-only status lookup for a single order. Out of scope: changing orders, returns, and notifications.

## 2. High-level functional requirements

| ID | Requirement | Priority |
|---|---|---|
| FR-01 | The API returns the consolidated status of a single order, identified by its order ID. | Must |
| FR-02 | The consolidated status is derived from the OMS order status and, once the order has shipped, from the carrier's shipment status (see table 5.2). | Must |
| FR-03 | If the order does not exist in OMS, the API returns 404 Not Found. | Must |
| FR-04 | Shipment details are returned only once the order has shipped. | Must |
| FR-05 | Payment details are returned only to callers that hold the scope `orders.payment.read`. | Must |
| FR-06 | If the carrier service is unavailable, the API still returns the order, without shipment details. | Should |
| FR-07 | Every request is audit-logged with the caller's client ID and the order ID. | Must |
| FR-08 | The API responds within 500 ms at the 95th percentile. | Should |

## 3. Consumers and security

- Consumers: the mobile app (through the API gateway) and the customer service portal.
- Authentication: OAuth 2.0 client credentials. The API validates the JWT bearer token.
- Scopes: `orders.read` is required for every call; `orders.payment.read` unlocks payment details.

## 4. API flow

![Figure 1: Order Status API flow](order-status-flow.png)

1. The client calls `GET /v1/orders/{orderId}/status` with a bearer token.
2. The API validates the JWT and checks for the `orders.read` scope.
3. The API calls OMS `GET /oms/v2/orders/{orderNo}` to get the order header and lines.
4. If the OMS status is `S` (shipped) or `D` (delivered), the API calls the Carrier Gateway `GET /carrier/v1/shipments?orderRef={orderNo}`.
5. The API calls the Payment Service `GET /payments/v1/orders/{orderNo}/summary`.
6. The API maps the responses as described in sections 5 and 6 and returns 200 OK.
7. The API writes the audit record (FR-07).

Error handling:

- OMS returns 404: the API returns 404 Not Found (FR-03).
- The Carrier Gateway times out: the API returns the order without shipment details (FR-06).

## 5. Integration mappings

### 5.1 OMS: order header

Source: OMS `GET /oms/v2/orders/{orderNo}`.

| OMS field | Type | Mandatory | Description |
|---|---|---|---|
| orderNo | string(12) | Yes | Order number |
| custRef | string(20) | No | Customer reference entered at checkout |
| ordStatus | string(1) | Yes | N = New, P = Picking, S = Shipped, C = Completed, X = Cancelled |
| createdTs | long | Yes | Creation time, epoch milliseconds |
| channel | string | Yes | WEB, APP or STORE |
| lines[].sku | string | Yes | Product SKU |
| lines[].qty | int | Yes | Quantity ordered |
| lines[].unitPrice | decimal(10,2) | Yes | Unit price |

### 5.2 Status derivation

| OMS ordStatus | Carrier shipStatus | API status |
|---|---|---|
| N | (not called) | RECEIVED |
| P | (not called) | PROCESSING |
| S | IN_TRANSIT | SHIPPED |
| S | DLV | DELIVERED |
| C | (not called) | DELIVERED |
| X | (not called) | CANCELLED |

### 5.3 Carrier Gateway: shipment

Source: Carrier Gateway `GET /carrier/v1/shipments?orderRef={orderNo}`. The response is a list of shipments.

| Carrier field | Type | Mandatory | Description |
|---|---|---|---|
| trackingNo | string | Yes | Carrier tracking number |
| carrierCode | string(4) | Yes | Carrier code, for example DHLX or UPSS |
| shipStatus | string | Yes | IN_TRANSIT, DLV, EXCEPTION or RETURNED |
| eta | string (yyyyMMdd) | No | Estimated delivery date |
| lastScan.location | string | No | Location of the last scan |
| lastScan.ts | string | No | Time of the last scan |

### 5.4 Payment Service: payment summary

Source: Payment Service `GET /payments/v1/orders/{orderNo}/summary`.

| Payment field | Type | Mandatory | Description |
|---|---|---|---|
| payStatus | string | Yes | AUTHORISED, CAPTURED, REFUNDED or FAILED |
| capturedAmount | string | No | Amount captured, for example "125,50" |
| lastUpdated | string (date-time) | Yes | Time of the last payment event |

## 6. Final API mapping

Response of `GET /v1/orders/{orderId}/status`, status 200.

| API field | Type | Mandatory | Source | Rule |
|---|---|---|---|---|
| orderId | string | Yes | OMS orderNo | Copy |
| customerReference | string | Yes | OMS custRef | Copy |
| status | enum | Yes | Derived | See table 5.2 |
| createdAt | string (date-time) | Yes | OMS createdTs | Convert epoch milliseconds to ISO-8601 |
| shipment.trackingNumber | string | No | Carrier trackingNo | Copy |
| shipment.carrier | string | No | Carrier carrierCode | Map the code to the carrier's name |
| shipment.estimatedDelivery | string (date) | No | Carrier eta | Convert yyyyMMdd to an ISO-8601 date |
| shipment.lastLocation | string | No | Carrier lastScan.location | Copy |
| payment.status | enum | No | Payment payStatus | Copy |
| payment.amount | number | No | Payment capturedAmount | Convert to a number |
| payment.currency | string | No | Payment currencyCode | Copy |

## 7. Non-functional requirements

- Availability: 99.9% per month.
- Performance: see FR-08.
- Timeouts and retries for each back-end call: to be agreed with the integration owners.
- Logging: no personal data in application logs.

## 8. Open points

- Confirm whether order lines should be returned to clients.
