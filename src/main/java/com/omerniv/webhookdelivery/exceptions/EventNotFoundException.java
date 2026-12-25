package com.omerniv.webhookdelivery.exceptions;

/** No event has the requested id; the message tells the caller which id. */
public class EventNotFoundException extends RuntimeException {

    public EventNotFoundException(String message) {
        super(message);
    }
}
