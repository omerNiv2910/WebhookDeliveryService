package com.omerniv.webhookdelivery.api;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class HealthController {

    /** Empty on purpose: the web server starts after the rest of the application, so any answer means ready. */
    @GetMapping("/health")
    void health() {
    }
}
