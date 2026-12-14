package com.precare.health;

import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.tags.Tag;

/** Liveness probe at the same path as the original backend. Detailed health is at /actuator/health. */
@RestController
@Tag(name = "System")
public class SystemController {

    @GetMapping("/health")
    public Map<String, String> health() {
        return Map.of("status", "ok");
    }
}
