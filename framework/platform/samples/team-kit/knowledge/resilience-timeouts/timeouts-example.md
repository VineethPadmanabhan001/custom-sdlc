# Example: timeouts on a client, and a time budget

A sketch for Spring Boot 4 and Java 25. The names and the values are examples. Replace each `[TEAM: ...]` gap with your team's facts.

## Properties

```yaml
payments:
  base-url: "[TEAM: the Payment Service's base URL]"
  connect-timeout: 200ms   # [TEAM: the agreed value]
  read-timeout: 800ms      # [TEAM: the agreed value]
```

## A client with both timeouts

```java
@ConfigurationProperties("payments")
record PaymentProperties(URI baseUrl, Duration connectTimeout, Duration readTimeout) {
}

@Bean
RestClient paymentRestClient(PaymentProperties props) {
    HttpClient http = HttpClient.newBuilder()
            .connectTimeout(props.connectTimeout())   // M1: connect timeout
            .build();
    JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
    factory.setReadTimeout(props.readTimeout());     // M1: read timeout
    return RestClient.builder()
            .baseUrl(props.baseUrl().toString())
            .requestFactory(factory)
            .build();
}
```

A timeout reaches the code as a `ResourceAccessException`. Catch it in the client. Turn it into the outcome the design names (M6).

## A worked time budget

The design asks for 500 ms at the 95th percentile, and calls three back ends. The values below only show the sum. They are not agreed values.

| Call | Runs | Read timeout | Retries | Worst case |
|---|---|---|---|---|
| OMS | first | 200 ms | none | 200 ms |
| Carrier Gateway | after OMS | 250 ms | none | 250 ms |
| Payment Service | after OMS | 250 ms | none | 250 ms |

In sequence, the worst case is 700 ms: over the budget (M3). Side by side, the carrier and payment calls take 250 ms together, so the worst case is 450 ms. See `concurrency.parallel-calls` for the rules of side-by-side calls.

A retry adds its timeout and its back-off to the sum. Here, one retry of the OMS call would take the worst case over the budget.
