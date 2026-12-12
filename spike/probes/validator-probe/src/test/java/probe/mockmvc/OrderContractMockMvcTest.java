package probe.mockmvc;

import static com.atlassian.oai.validator.mockmvc.OpenApiValidationMatchers.openApi;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.atlassian.oai.validator.mockmvc.OpenApiValidationFilter;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import probe.OrderController;
import probe.Spec;

class OrderContractMockMvcTest {

    private static final String SPEC = Spec.load();

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new OrderController())
            .addFilters(new OpenApiValidationFilter(SPEC)).build();

    @Test
    void responseThatMatchesTheContractPasses() throws Exception {
        mvc.perform(get("/v1/orders/{n}/status", "A-1001").header("Authorization", "Bearer test"))
                .andExpect(status().isOk())
                .andExpect(openApi().isValid(SPEC));
    }

    @Test
    void responseThatBreaksTheContractIsCaught() {
        Throwable t = assertThrows(Throwable.class, () ->
                mvc.perform(get("/v1/orders/{n}/status", "BAD-1").header("Authorization", "Bearer test"))
                        .andExpect(openApi().isValid(SPEC)));
        String all = allMessages(t);
        System.out.println("VALIDATOR SAID: " + all); // record this text (README, check 17)
        assertTrue(all.contains("createdAt"), "the message should name the missing field: " + all);
    }

    private static String allMessages(Throwable t) {
        StringBuilder sb = new StringBuilder();
        for (; t != null; t = t.getCause()) {
            sb.append(t.getClass().getSimpleName()).append(": ").append(t.getMessage()).append(" | ");
        }
        return sb.toString();
    }
}
