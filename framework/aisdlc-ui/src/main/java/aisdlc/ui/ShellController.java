package aisdlc.ui;

import aisdlc.core.Json;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * The shell's own routes (section 9.2): health, shutdown and the notifications stream. Like every route but
 * {@code /launch}, each needs the cookie (8.4).
 */
@Controller
public class ShellController {

    private final UiContext context;
    private final UiShutdown shutdown;
    private final Notifications notifications;
    private final ConfigurableApplicationContext applicationContext;

    public ShellController(UiContext context, UiShutdown shutdown, Notifications notifications,
                           ConfigurableApplicationContext applicationContext) {
        this.context = context;
        this.shutdown = shutdown;
        this.notifications = notifications;
        this.applicationContext = applicationContext;
    }

    /** {@code GET /health}: {@code {"status":"up","version":"<v>"}}. */
    @GetMapping("/health")
    @ResponseBody
    public ResponseEntity<String> health() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", shutdown.stopped() ? "stopping" : "up");
        m.put("version", context.version());
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(Json.compact(m));
    }

    /**
     * {@code POST /shutdown} (8.6), behind a confirmation. With {@code confirm=yes} (which {@code app.js} sets once the
     * developer confirms) the UI stops; without it, the page asks, so the form works without JavaScript too.
     */
    @PostMapping("/shutdown")
    public String shutdown(@RequestParam(name = "confirm", required = false) String confirm, Model model) {
        boolean confirmed = "yes".equals(confirm);
        model.addAttribute("stopped", confirmed);
        if (confirmed) {
            shutdown.stopAndExit(applicationContext);
        }
        return "shell/shutdown";
    }

    /** {@code GET /notifications/stream} (9.11): waiting approvals and run states, all repos. */
    @GetMapping("/notifications/stream")
    public SseEmitter notifications() {
        return notifications.subscribe();
    }
}
