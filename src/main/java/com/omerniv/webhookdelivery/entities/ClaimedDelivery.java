package com.omerniv.webhookdelivery.entities;

import java.util.UUID;

/**
 * A delivery claimed for sending. {@code attempts} counts the attempts before this one.
 * {@code secret} is null if the subscription's deliveries are not signed.
 */
public record ClaimedDelivery(
        String eventId, UUID subscriptionId, String url, int attempts, String payload, String secret) {

    /** The generated one would print the payload and the secret. */
    @Override
    public String toString() {
        return "ClaimedDelivery[eventId=" + eventId + ", subscriptionId=" + subscriptionId + "]";
    }
}
