package com.omerniv.webhookdelivery.entities;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

public record DeliveryEntry(
        @JsonProperty("subscription_id") UUID subscriptionId,
        DeliveryStatus status,
        int attempts,
        @JsonProperty("last_error") String lastError) {
}
