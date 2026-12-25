package com.omerniv.webhookdelivery.exceptions;

/** The caller sent input that cannot be accepted; the message tells them why. */
public class InvalidRequestException extends RuntimeException {

    public InvalidRequestException(String message) {
        super(message);
    }
}
