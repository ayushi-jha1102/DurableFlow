package io.durableflow.server.rest;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Serves the embedded DurableFlow Operator Console at {@code /console}.
 */
@Controller
public class ConsoleController {

    @GetMapping("/console")
    public String console() {
        return "forward:/index.html";
    }
}
