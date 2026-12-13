package probe;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** One GET operation from the stand-in contract: getOrderStatus. The JSON is written by hand, so the probe needs no Jackson. */
@RestController
public class OrderController {

    @GetMapping(value = "/v1/orders/{orderNumber}/status", produces = "application/json")
    public String getOrderStatus(@PathVariable("orderNumber") String orderNumber) {
        if (orderNumber.startsWith("BAD")) {
            // Breaks the contract on purpose: "createdAt" is missing and "status" is a number, not one of the enum strings.
            return "{\"orderNumber\":\"" + orderNumber + "\",\"status\":42}";
        }
        return "{\"orderNumber\":\"" + orderNumber + "\",\"status\":\"SHIPPED\",\"createdAt\":\"2026-01-15T10:30:00Z\"}";
    }
}
