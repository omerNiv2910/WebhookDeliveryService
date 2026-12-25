package com.omerniv.webhookdelivery.api;

import com.omerniv.webhookdelivery.entities.Subscriber;
import com.omerniv.webhookdelivery.entities.SubscriptionResponse;
import com.omerniv.webhookdelivery.service.SubscriberService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SubscriberController {

    private final SubscriberService subscriberService;

    SubscriberController(SubscriberService subscriberService) {
        this.subscriberService = subscriberService;
    }

    @PostMapping("/subscriptions")
    @ResponseStatus(HttpStatus.CREATED)
    SubscriptionResponse register(@RequestBody Subscriber subscriber) {
        return new SubscriptionResponse(subscriberService.register(subscriber));
    }
}
