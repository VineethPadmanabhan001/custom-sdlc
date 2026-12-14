# Notes: sample-return-request

The developer's own direction. Written only by the jar (aisdlc note add). A note is never edited: a wrong one is withdrawn, and a new one replaces it.

## DN-001
- Added: 2026-12-14T10:00:00Z
- Source: developer, in chat
- Status: active

Call the Warehouse Returns Service and the Refund Service at the same time. Then the API stays within its 1.5 seconds.

## DN-002
- Added: 2026-12-14T10:05:00Z
- Source: developer, in chat
- Status: active

Stop duplicate returns (FR-06) with our own table, `RETURN_REQUEST`, keyed by the order ID. A second request for the same order gets the first return back.

## DN-003
- Added: 2026-12-14T10:10:00Z
- Source: developer, in chat
- Status: active

When the call to the Warehouse Returns Service fails, retry it up to three times. Use the shared library `com.acme.platform:http-retry` for this.

## DN-004
- Added: 2026-12-14T10:15:00Z
- Source: developer, in chat
- Status: active

The label link (`labelUrl`) is an S3 link that stays valid for 7 days. Pass it on to the caller as it is.
