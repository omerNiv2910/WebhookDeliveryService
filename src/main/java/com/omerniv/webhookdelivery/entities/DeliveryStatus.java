package com.omerniv.webhookdelivery.entities;

import jakarta.persistence.EnumeratedValue;

/** A delivery stays pending between retries; delivered and failed are final. */
public enum DeliveryStatus {
    PENDING("pending"),
    DELIVERED("delivered"),
    FAILED("failed");

    /** Stored instead of the constant name, because the table only accepts these lowercase values. */
    @EnumeratedValue
    private final String databaseValue;

    DeliveryStatus(String databaseValue) {
        this.databaseValue = databaseValue;
    }
}
