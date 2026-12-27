package com.omerniv.webhookdelivery.entities;

/** Response body of {@code POST /events}: the id of the accepted event. */
public record EventResponse(String id) {
}
