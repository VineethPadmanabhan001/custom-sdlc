# Orders domain: integration standards

The orders team's standards for its services and libraries. The tech lead keeps this page up to date.

## Library names

- The groupId is `com.acme.<domain>`, for example `com.acme.orders`. Nobody uses the domain `common`.
- The artifactId is in lower case, with hyphens between the words: `<domain>-<purpose>`, for example `orders-status-rules`.
- A name says what the library does. Names such as `utils`, `helper` or `common` are not allowed.
- Each library has its own repo, one team that owns it, and the parent POM `com.acme:acme-parent`.

## Logging

- Log the order number, the client ID and the outcome of each back-end call.
- Do not log response bodies. They can hold personal data, such as a customer reference or an address.

## Test doubles

- In tests, the WireMock stubs of the `carrier-gateway-stubs` repo stand in for the Carrier Gateway.
- OMS and the Payment Service have no shared stubs yet. Each service writes its own.
