package com.omerniv.webhookdelivery.exceptions;

/** A message in Kafka is not an event, so trying again cannot help. */
public class UnreadableEventException extends RuntimeException {

    public UnreadableEventException(String message) {
        super(message);
    }
}
