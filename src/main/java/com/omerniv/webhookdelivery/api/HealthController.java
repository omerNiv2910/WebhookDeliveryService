package com.omerniv.webhookdelivery.api;

import com.omerniv.webhookdelivery.kafka.EventsListener;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class HealthController {

    private final EventsListener eventsListener;

    HealthController(EventsListener eventsListener) {
        this.eventsListener = eventsListener;
    }

    @GetMapping("/health")
    ResponseEntity<Void> health() {
        return ResponseEntity.status(eventsListener.isReady() ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE)
                .build();
    }
}
