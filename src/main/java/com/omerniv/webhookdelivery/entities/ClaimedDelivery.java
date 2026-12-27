package com.omerniv.webhookdelivery.entities;

import java.util.UUID;

/**
 * A delivery claimed for sending. {@code attempts} counts the attempts before this one.
 * Must not be logged as a whole, because it holds the payload.
 */
public record ClaimedDelivery(String eventId, UUID subscriptionId, String url, int attempts, String payload) {
}
