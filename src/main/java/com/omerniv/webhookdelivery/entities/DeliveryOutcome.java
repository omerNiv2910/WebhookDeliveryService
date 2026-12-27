package com.omerniv.webhookdelivery.entities;

/** What to save after an attempt. The delay counts only while the delivery stays pending. */
public record DeliveryOutcome(DeliveryStatus status, String lastError, long retryDelayMs) {
}
