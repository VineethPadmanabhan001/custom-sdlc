package aisdlc.ui;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.stereotype.Controller;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * The POM's libraries work together (O-53, O-55): Spring Boot 4.0.7 with Spring MVC, Thymeleaf and the test starter, on
 * the class path that also holds Jackson 2.23.0 and both SDKs. A test-only controller renders a test-only template with
 * {@code th:text}, which escapes. The application of this test is its own, not {@link UiApplication}, and it starts no
 * server.
 */
@SpringBootTest(classes = UiStackTest.StackApp.class, webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class UiStackTest {

    @Autowired
    MockMvc mvc;

    @Test
    void aThymeleafPageRendersAndEscapesText() throws Exception {
        mvc.perform(get("/ui-stack-test"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<p id=\"text\">&lt;img src=x onerror=alert(1)&gt;</p>")))
                .andExpect(content().string(not(containsString("<img"))));
    }

    // A plain @Configuration, not @SpringBootConfiguration: a second one would make every screen test that does not name
    // its classes fail with "Found multiple @SpringBootConfiguration" (WP33).
    @Configuration
    @EnableAutoConfiguration
    @Import(StackController.class)
    static class StackApp {
    }

    @Controller
    static class StackController {

        @GetMapping("/ui-stack-test")
        String page(Model model) {
            model.addAttribute("text", "<img src=x onerror=alert(1)>");
            return "ui-stack-test";
        }
    }
}
