package com.omerniv.webhookdelivery.dao;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class DatabaseSchemaTests {

    private static final String EVENT_ID = "evt_123";
    private static final UUID SUBSCRIPTION_ID = UUID.randomUUID();

    @Autowired
    private JdbcClient jdbc;

    @Test
    void queueIndexCoversOnlyPendingDeliveries() {
        String definition = jdbc.sql("SELECT indexdef FROM pg_indexes WHERE indexname = 'deliveries_queue'")
                .query(String.class)
                .single();

        assertThat(definition)
                .contains("ON public.deliveries ")
                .contains("(next_attempt_at)")
                .endsWith("WHERE (status = 'pending'::text)");
    }

    @Test
    void payloadColumnIsJson() {
        String type = jdbc.sql("""
                        SELECT data_type FROM information_schema.columns
                        WHERE table_schema = 'public' AND table_name = 'events' AND column_name = 'payload'
                        """)
                .query(String.class)
                .single();

        assertThat(type).isEqualTo("json");
    }

    @Test
    void newDeliveryIsPendingAndDueImmediately() {
        insertEvent(EVENT_ID);
        insertSubscription(SUBSCRIPTION_ID);
        insertDelivery(EVENT_ID, SUBSCRIPTION_ID);

        // now() is fixed for the whole transaction, so the comparison is exact.
        var delivery = jdbc.sql("""
                        SELECT status, attempts, last_error, next_attempt_at = now() AS due_now
                        FROM deliveries
                        """)
                .query()
                .singleRow();

        assertThat(delivery)
                .containsEntry("status", "pending")
                .containsEntry("attempts", 0)
                .containsEntry("last_error", null)
                .containsEntry("due_now", true);
    }

    @ParameterizedTest
    @ValueSource(strings = {"pending", "delivered", "failed"})
    void everyDeliveryStatusIsAccepted(String status) {
        insertEvent(EVENT_ID);
        insertSubscription(SUBSCRIPTION_ID);
        insertDelivery(EVENT_ID, SUBSCRIPTION_ID);

        setStatus(status);

        assertThat(jdbc.sql("SELECT status FROM deliveries").query(String.class).single()).isEqualTo(status);
    }

    @Test
    void unknownDeliveryStatusIsRejected() {
        insertEvent(EVENT_ID);
        insertSubscription(SUBSCRIPTION_ID);
        insertDelivery(EVENT_ID, SUBSCRIPTION_ID);

        assertRejectedBy("deliveries_status_check", () -> setStatus("unknown"));
    }

    @Test
    void duplicateEventIdIsRejected() {
        insertEvent(EVENT_ID);

        assertRejectedBy("events_pkey", () -> insertEvent(EVENT_ID));
    }

    @Test
    void secondDeliveryOfSameEventToSameSubscriberIsRejected() {
        insertEvent(EVENT_ID);
        insertSubscription(SUBSCRIPTION_ID);
        insertDelivery(EVENT_ID, SUBSCRIPTION_ID);

        assertRejectedBy("deliveries_pkey", () -> insertDelivery(EVENT_ID, SUBSCRIPTION_ID));
    }

    @Test
    void deliveryForUnknownEventIsRejected() {
        insertSubscription(SUBSCRIPTION_ID);

        assertRejectedBy("deliveries_event_id_fkey", () -> insertDelivery(EVENT_ID, SUBSCRIPTION_ID));
    }

    @Test
    void deliveryForUnknownSubscriberIsRejected() {
        insertEvent(EVENT_ID);

        assertRejectedBy("deliveries_subscription_id_fkey", () -> insertDelivery(EVENT_ID, SUBSCRIPTION_ID));
    }

    @Test
    void emptySubscriptionSecretIsRejected() {
        insertSubscription(SUBSCRIPTION_ID);

        assertRejectedBy("subscriptions_secret_check",
                () -> jdbc.sql("UPDATE subscriptions SET secret = ''").update());
    }

    private void insertEvent(String id) {
        jdbc.sql("INSERT INTO events (id, type, payload) VALUES (?, 'order.created', '{}')")
                .param(id)
                .update();
    }

    private void insertSubscription(UUID id) {
        jdbc.sql("INSERT INTO subscriptions (id, url) VALUES (?, 'http://receiver:9000/hook/a')")
                .param(id)
                .update();
    }

    private void insertDelivery(String eventId, UUID subscriptionId) {
        jdbc.sql("INSERT INTO deliveries (event_id, subscription_id) VALUES (?, ?)")
                .params(eventId, subscriptionId)
                .update();
    }

    private void setStatus(String status) {
        jdbc.sql("UPDATE deliveries SET status = ?").param(status).update();
    }

    private static void assertRejectedBy(String constraint, Runnable statement) {
        assertThatExceptionOfType(DataIntegrityViolationException.class)
                .isThrownBy(statement::run)
                .withMessageContaining("constraint \"" + constraint + "\"");
    }
}
