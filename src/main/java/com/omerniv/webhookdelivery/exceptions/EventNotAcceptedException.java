package com.omerniv.webhookdelivery.exceptions;

/**
 * Kafka did not confirm the event, so it may or may not be stored;
 * the caller can safely send it again with the same id.
 */
public class EventNotAcceptedException extends RuntimeException {

    public EventNotAcceptedException(String message, Throwable cause) {
        super(message, cause);
    }
}
