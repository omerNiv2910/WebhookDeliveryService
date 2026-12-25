package com.omerniv.webhookdelivery.entities;

import jakarta.persistence.Embeddable;
import java.util.UUID;

/** Key of a delivery: an event has one delivery per subscriber. */
@Embeddable
public record DeliveryId(String eventId, UUID subscriptionId) {
}
