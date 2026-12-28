package com.omerniv.webhookdelivery.entities;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class ClaimedDeliveryTests {

    @Test
    void textFormShowsTheIdsButNotThePayloadOrSecret() {
        UUID subscriptionId = UUID.randomUUID();
        var delivery = new ClaimedDelivery(
                "evt_1", subscriptionId, "http://receiver:9000/a", 0, "{\"card\":\"private\"}",
                "test-secret-0123456789");

        assertThat(delivery.toString())
                .contains("evt_1", subscriptionId.toString())
                .doesNotContain("private", "test-secret-0123456789");
    }
}
