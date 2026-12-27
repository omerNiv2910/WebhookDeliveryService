package com.omerniv.webhookdelivery.entities;

import com.fasterxml.jackson.annotation.JsonValue;
import jakarta.persistence.EnumeratedValue;

/** A delivery stays pending between retries; delivered and failed are final. */
public enum DeliveryStatus {
    PENDING("pending"),
    DELIVERED("delivered"),
    FAILED("failed");

    /** Used in the table and the API instead of the constant name, because both define these lowercase values. */
    @JsonValue
    @EnumeratedValue
    private final String value;

    DeliveryStatus(String value) {
        this.value = value;
    }

    public String getValue() {
        return value;
    }
}
