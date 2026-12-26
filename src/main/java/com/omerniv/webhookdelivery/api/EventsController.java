package com.omerniv.webhookdelivery.api;

import com.omerniv.webhookdelivery.entities.Event;
import com.omerniv.webhookdelivery.entities.EventDeliveriesResponse;
import com.omerniv.webhookdelivery.entities.EventResponse;
import com.omerniv.webhookdelivery.service.EventsService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class EventsController {

    private final EventsService eventsService;

    EventsController(EventsService eventsService) {
        this.eventsService = eventsService;
    }

    @PostMapping("/events")
    @ResponseStatus(HttpStatus.ACCEPTED)
    EventResponse submit(@RequestBody Event event) {
        eventsService.submit(event);
        return new EventResponse(event.getId());
    }

    @GetMapping("/events/{id}/deliveries")
    EventDeliveriesResponse findDeliveries(@PathVariable("id") String eventId) {
        return new EventDeliveriesResponse(eventId, eventsService.findDeliveries(eventId));
    }
}
