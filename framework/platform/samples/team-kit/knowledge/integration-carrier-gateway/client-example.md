# Example: the Carrier Gateway client

A sketch for Spring Boot 4 and Java 25. The class and property names are examples. Replace each `[TEAM: ...]` gap with your team's facts.

## Configuration

```yaml
carrier:
  base-url: "[TEAM: the gateway's base URL in this environment]"
  connect-timeout: 300ms   # [TEAM: the agreed value]
  read-timeout: 1s         # [TEAM: the agreed value]
```

```java
@ConfigurationProperties("carrier")
record CarrierProperties(URI baseUrl, Duration connectTimeout, Duration readTimeout) {
}
```

## The client

The client is the only class that knows the gateway (M1). It maps every failure to one exception type (M5).

```java
@Component
class CarrierGatewayClient {

    private final RestClient rest;

    CarrierGatewayClient(CarrierProperties props,
            @Qualifier("carrierTokens") ClientHttpRequestInterceptor tokens) { // from security.token-service
        HttpClient http = HttpClient.newBuilder().connectTimeout(props.connectTimeout()).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(props.readTimeout());                         // M4
        this.rest = RestClient.builder()
                .baseUrl(props.baseUrl().toString())                         // M2
                .requestFactory(factory)
                .requestInterceptor(tokens)                                  // M3
                .build();
    }

    List<Shipment> shipments(String orderNo) {
        try {
            GatewayShipment[] body = rest.get()
                    .uri("/carrier/v1/shipments?orderRef={orderNo}", orderNo)
                    .retrieve()
                    .body(GatewayShipment[].class);
            return body == null ? List.of() : Arrays.stream(body).map(GatewayShipment::toShipment).toList();
        } catch (RestClientException e) {
            // [TEAM: does the gateway answer 404 for an order with no shipment? If so, return List.of() for it.]
            throw new CarrierUnavailableException("carrier call failed for an order", e); // M5, M8: no body
        }
    }
}
```

## The client's own types

The gateway's types stay in the client's package (M6). An unknown status maps to a fallback (M7).

```java
record GatewayShipment(String trackingNo, String carrierCode, String shipStatus, String eta) {

    Shipment toShipment() {
        return new Shipment(trackingNo, carrierCode, ShipmentStatus.fromGateway(shipStatus), eta);
    }
}

enum ShipmentStatus {
    IN_TRANSIT, DELIVERED, EXCEPTION, RETURNED, UNKNOWN;

    static ShipmentStatus fromGateway(String code) {
        return switch (code == null ? "" : code) {
            case "IN_TRANSIT" -> IN_TRANSIT;
            case "DLV" -> DELIVERED;
            case "EXCEPTION" -> EXCEPTION;
            case "RETURNED" -> RETURNED;
            default -> UNKNOWN; // [TEAM: the fallback status the design names]
        };
    }
}
```

## Tests

Run the client against a stub server, not against the real gateway (M9). Cover a success, a timeout, a 5xx answer and an unknown status. A stub that answers after the read timeout shows the timeout case.
