package com.omerniv.webhookdelivery.api;

import com.omerniv.webhookdelivery.entities.EventDeliveriesResponse;
import com.omerniv.webhookdelivery.service.EventsService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
class EventsController {

    private final EventsService eventsService;

    EventsController(EventsService eventsService) {
        this.eventsService = eventsService;
    }

    @GetMapping("/events/{id}/deliveries")
    EventDeliveriesResponse findDeliveries(@PathVariable("id") String eventId) {
        return new EventDeliveriesResponse(eventId, eventsService.findDeliveries(eventId));
    }
}
