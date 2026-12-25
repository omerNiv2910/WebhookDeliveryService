package com.omerniv.webhookdelivery.entities;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

public record EventDeliveriesResponse(@JsonProperty("event_id") String eventId, List<DeliveryEntry> deliveries) {
}
