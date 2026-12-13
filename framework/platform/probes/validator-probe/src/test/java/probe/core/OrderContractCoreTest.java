package probe.core;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.atlassian.oai.validator.OpenApiInteractionValidator;
import com.atlassian.oai.validator.model.SimpleRequest;
import com.atlassian.oai.validator.model.SimpleResponse;
import com.atlassian.oai.validator.report.ValidationReport;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import probe.OrderController;
import probe.Spec;

/**
 * Sketch of the fallback in design section 9, check 17. A thin adapter of our own: MockMvc makes the call,
 * and the validator core (no Spring inside it) judges the request and response.
 */
class OrderContractCoreTest {

    private final OpenApiInteractionValidator validator = OpenApiInteractionValidator.createFor(Spec.load()).build();
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new OrderController()).build();

    private ValidationReport check(String orderNumber) throws Exception {
        String path = "/v1/orders/" + orderNumber + "/status";
        MockHttpServletResponse res = mvc.perform(get(path).header("Authorization", "Bearer test")).andReturn().getResponse();
        var request = SimpleRequest.Builder.get(path).withHeader("Authorization", "Bearer test").build();
        var response = SimpleResponse.Builder.status(res.getStatus())
                .withContentType(res.getContentType()).withBody(res.getContentAsString()).build();
        return validator.validate(request, response);
    }

    @Test
    void responseThatMatchesTheContractPasses() throws Exception {
        ValidationReport report = check("A-1001");
        assertFalse(report.hasErrors(), report.getMessages().toString());
    }

    @Test
    void responseThatBreaksTheContractIsCaught() throws Exception {
        ValidationReport report = check("BAD-1");
        System.out.println("VALIDATOR SAID: " + report.getMessages()); // record this text (README, check 17)
        assertTrue(report.hasErrors());
    }
}
