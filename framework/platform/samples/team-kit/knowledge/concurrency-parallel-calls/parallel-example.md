# Example: two calls side by side

A sketch for Spring Boot 4 and Java 25, from the sample Order Status API. The OMS call runs first, because the carrier call needs the order's status. Then the carrier and payment calls run side by side.

The design states the outcome of a carrier failure (FR-06): the order comes back without shipment details. It states no outcome for a payment failure. So the example leaves that one open, as M4 requires.

## The executor

```java
@Bean(destroyMethod = "close")
ExecutorService backEndCalls() {
    // M2: virtual threads. M6: the caller's security context goes with each task.
    return new DelegatingSecurityContextExecutorService(Executors.newVirtualThreadPerTaskExecutor());
}
```

The trace and log context need more. On a Spring task executor, Spring's `ContextPropagatingTaskDecorator` carries them, through Micrometer's context propagation. [TEAM: the team's way to carry them.]

## The calls

```java
OrderStatus status(String orderNo, boolean mayReadPayment) {
    Order order = oms.order(orderNo); // first: the carrier call needs its status (M1)

    CompletableFuture<Optional<List<Shipment>>> shipments = order.shipped()
            ? CompletableFuture.supplyAsync(() -> Optional.of(carrier.shipments(orderNo)), backEndCalls)
                    .orTimeout(deadline.toMillis(), TimeUnit.MILLISECONDS)          // M3
                    .exceptionally(e -> Optional.empty())                            // M4: FR-06
            : CompletableFuture.completedFuture(Optional.of(List.of()));             // not shipped: complete

    CompletableFuture<Optional<PaymentSummary>> payment = mayReadPayment            // security.endpoint-auth M4
            ? CompletableFuture.supplyAsync(() -> Optional.of(payments.summary(orderNo)), backEndCalls)
                    .orTimeout(deadline.toMillis(), TimeUnit.MILLISECONDS)          // M3
            // M4: no outcome is stated for a payment failure, so this sketch has no fallback.
            // [TEAM: settle it in the clarifications record. Until then, the request fails.]
            : CompletableFuture.completedFuture(Optional.empty());

    // Optional.empty() for shipments means "carrier data not available".
    // The response marks it as the contract defines (M5).
    return OrderStatus.of(order, shipments.join(), payment.join());
}
```

`orTimeout` ends the wait, not the call. The call's own read timeout ends it (`resilience.timeouts`).

## The tests

Cover each failure (M8):
- the carrier fails alone: the order comes back without shipment details, marked as partial;
- the payment call fails alone: the outcome the clarifications record states;
- both fail;
- one call passes the deadline: the answer still comes back in time.
