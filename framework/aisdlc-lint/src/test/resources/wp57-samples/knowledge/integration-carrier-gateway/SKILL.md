---
name: integration-carrier-gateway
description: Call the Carrier Gateway from a Spring Boot service to read the shipments of an order. A sample.
metadata:
  aisdlc-id: integration.carrier-gateway
  aisdlc-kind: integration
  aisdlc-aliases: "carrier gateway, carrier service, carrier api, shipment tracking"
  aisdlc-requires: "security.token-service, resilience.timeouts"
  aisdlc-owner: "tech-lead"
  aisdlc-sample: "true"
---

# Carrier Gateway (sample)

This is a sample. Replace each `[TEAM: ...]` gap with your team's own facts. Remove this note and `aisdlc-sample` when you are done.

## Use when

The work calls the Carrier Gateway, for example to read the shipments of an order.

## Questions

- Which gateway operations does the service call, and which version of the gateway's API?
- An order can have several shipments. Which one does the service use, or does it return them all?
- Which shipment statuses can the gateway return? What does the service do with a status it does not know?
- What does the service return when the gateway is slow or down?
- How does the client tell "not shipped yet" from "carrier data not available"?
- Who owns the list of carrier codes, and what happens with an unknown code?
- Does the gateway limit the calls of each client? If so, at what rate?
- Which response fields hold personal data that must stay out of the logs?

## Must

M1. Call the gateway through one client class only, for example `CarrierGatewayClient`.

M2. Read the gateway's base URL from configuration, never from a literal in code.

M3. Get each access token from the token service client, as `security.token-service` requires.

M4. Set the connect and read timeouts that `resilience.timeouts` requires on this client.

M5. Map every gateway failure to one exception type, for example `CarrierUnavailableException`.

M6. Map each response to the service's own model inside the client. No gateway type leaves the client's package.

M7. Accept an unknown `shipStatus` value without failing. Map it to the fallback status that the design names.

M8. Never log the gateway's response body, the bearer token or the `Authorization` header.

M9. Test the client against a stub server: a success, a timeout, a 5xx answer and an unknown status.

## How

- **Client:** Spring Framework's `RestClient`, or an HTTP interface (`@HttpExchange`) on top of it. [TEAM: the gateway's own client library and its version, if the team has one. Add it to `aisdlc-artifacts` as `group:artifact:major`, so the jar finds it in the POM.]
- **Addresses:** [TEAM: the gateway's base URL in each environment, or where the team keeps them.]
- **Configuration:** one prefix for the client, for example `carrier.base-url` and `carrier.read-timeout`. [TEAM: the team's naming rule for properties.]
- **Sign-in:** the token service client adds the bearer token to each call (`security.token-service`).
- **Pattern:** one client class, one exception type, and the service's own `Shipment` record. The example shows all three.
- **Stub:** [TEAM: the approved stub tool and version, for example WireMock.]

## Check

M1: Search the code for the gateway's path and host. Only the client class holds them.

M2: The base URL comes from a property. No string literal in the code names the gateway's host.

M3: The client gets its token from the token service client. No code builds the header by hand.

M4: The client's request factory sets both timeouts from configuration.

M5: A test makes the stub time out, then answer 500. Both give the one exception type.

M6: No class outside the client's package imports a gateway type.

M7: A test sends an unknown `shipStatus`. The client maps it to the fallback status.

M8: Read the log calls in the client. None writes the body or a header.

M9: The client's tests cover the four cases.

## References

- `client-example.md`: a client class with its configuration, its error mapping and its own types.
