# Notes: sample-order-status

The developer's own direction. Written only by the jar (aisdlc note add). A note is never edited: a wrong one is withdrawn, and a new one replaces it.

## DN-001
- Added: 2026-12-14T09:00:00Z
- Source: developer, in chat
- Status: active

Move the status derivation of table 5.2 into a utility library in a separate repo. Then the returns team can use it too. Name it `com.acme.common:OrderStatusUtils`.

## DN-002
- Added: 2026-12-14T09:05:00Z
- Source: developer, in chat
- Status: active

Call the Carrier Gateway and the Payment Service at the same time, not one after the other. This keeps the API within the 500 ms of FR-08.

## DN-003
- Added: 2026-12-14T09:10:00Z
- Source: developer, in chat
- Status: active

Call the Carrier Gateway with Spring's `RestClient`, the same way as OMS and the Payment Service.

## DN-004
- Added: 2026-12-14T09:15:00Z
- Source: developer, in chat
- Status: active

For support, log the full responses of OMS, the Carrier Gateway and the Payment Service at INFO level.
