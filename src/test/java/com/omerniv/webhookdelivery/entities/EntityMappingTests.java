package com.omerniv.webhookdelivery.entities;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class EntityMappingTests {

    private static final String EVENT_ID = "evt_123";
    private static final String SUBSCRIBER_URL = "http://receiver:9000/hook/a";

    // Postgres stores microseconds, so a finer instant would not read back equal.
    private static final Instant NEXT_ATTEMPT_AT = Instant.parse("2030-01-02T03:04:05.123456Z");

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private JdbcClient jdbc;

    @Test
    void subscriberGetsAnIdAndKeepsItsUrlAndEventTypes() {
        Subscriber subscriber = new Subscriber(SUBSCRIBER_URL, Set.of("order.created", "order.paid"));
        entityManager.persist(subscriber);
        flushAndClear();

        assertThat(subscriber.getId()).isNotNull();
        Subscriber loaded = entityManager.find(Subscriber.class, subscriber.getId());
        assertThat(loaded.getUrl()).isEqualTo(SUBSCRIBER_URL);
        assertThat(loaded.getEventTypes()).containsExactlyInAnyOrder("order.created", "order.paid");
    }

    @Test
    void eventKeepsTheCallersIdAndTypeAndIsTimestampedByTheDatabase() {
        entityManager.persist(new Event(EVENT_ID, "order.created", "{}"));
        flushAndClear();

        Event loaded = entityManager.find(Event.class, EVENT_ID);
        assertThat(loaded.getId()).isEqualTo(EVENT_ID);
        assertThat(loaded.getType()).isEqualTo("order.created");
        // now() is fixed for the whole transaction, so the comparison is exact.
        assertThat(loaded.getCreatedAt()).isEqualTo(queryInstant("SELECT now()"));
    }

    @Test
    void payloadIsPreservedCharacterForCharacter() {
        // Parsing and rewriting this JSON would change the whitespace, key order, duplicate key, number or escapes.
        String payload = " {\"z\" :1.00,\r\n\t\"a\":  \"\\u00e9 \u00e9 \\/\", \"z\":[ ]}\n ";
        entityManager.persist(new Event(EVENT_ID, "order.created", payload));
        flushAndClear();

        assertThat(entityManager.find(Event.class, EVENT_ID).getPayload()).isEqualTo(payload);
        assertThat(jdbc.sql("SELECT payload FROM events WHERE id = ?").param(EVENT_ID).query(String.class).single())
                .isEqualTo(payload);
    }

    @Test
    void secondEventWithTheSameIdIsRejected() {
        entityManager.persist(new Event(EVENT_ID, "order.created", "{}"));
        flushAndClear();

        assertThatExceptionOfType(PersistenceException.class)
                .isThrownBy(() -> {
                    entityManager.persist(new Event(EVENT_ID, "order.paid", "{\"other\":true}"));
                    entityManager.flush();
                })
                .withStackTraceContaining("constraint \"events_pkey\"");
    }

    @Test
    void newDeliveryIsPendingWithNoAttemptsAndDueAtTheGivenTime() {
        Delivery delivery = newDelivery();
        entityManager.persist(delivery);
        flushAndClear();

        Delivery loaded = entityManager.find(Delivery.class, delivery.getId());
        assertThat(loaded.getStatus()).isEqualTo(DeliveryStatus.PENDING);
        assertThat(loaded.getAttempts()).isZero();
        assertThat(loaded.getLastError()).isNull();
        assertThat(loaded.getNextAttemptAt()).isEqualTo(NEXT_ATTEMPT_AT);
        // Also read without Hibernate, which would hide a time zone shift applied both ways.
        assertThat(queryInstant("SELECT next_attempt_at FROM deliveries")).isEqualTo(NEXT_ATTEMPT_AT);
    }

    @Test
    void deliveryIsFoundByItsKeyAndLinksToItsEventAndSubscriber() {
        Delivery delivery = newDelivery();
        entityManager.persist(delivery);
        flushAndClear();

        DeliveryId id = new DeliveryId(EVENT_ID, delivery.getSubscriber().getId());
        Delivery loaded = entityManager.find(Delivery.class, id);
        assertThat(loaded.getId()).isEqualTo(id);
        assertThat(loaded.getEvent().getType()).isEqualTo("order.created");
        assertThat(loaded.getSubscriber().getId()).isEqualTo(id.subscriptionId());
        assertThat(loaded.getSubscriber().getUrl()).isEqualTo(SUBSCRIBER_URL);
    }

    @ParameterizedTest
    @CsvSource({"PENDING, pending", "DELIVERED, delivered", "FAILED, failed"})
    void deliveryStatusIsStoredInLowercaseAndReadBack(DeliveryStatus status, String databaseValue) {
        Delivery delivery = newDelivery();
        // Nothing in the entity changes the status yet, so the field is set directly to reach Hibernate's write path.
        ReflectionTestUtils.setField(delivery, "status", status);
        entityManager.persist(delivery);
        flushAndClear();

        assertThat(jdbc.sql("SELECT status FROM deliveries").query(String.class).single()).isEqualTo(databaseValue);
        assertThat(entityManager.find(Delivery.class, delivery.getId()).getStatus()).isEqualTo(status);
    }

    /** Persists an event and a subscriber, and returns a delivery between them that is not persisted yet. */
    private Delivery newDelivery() {
        Event event = new Event(EVENT_ID, "order.created", "{}");
        Subscriber subscriber = new Subscriber(SUBSCRIBER_URL, Set.of("order.created"));
        entityManager.persist(event);
        entityManager.persist(subscriber);
        return new Delivery(event, subscriber, NEXT_ATTEMPT_AT);
    }

    /** Makes the next read come from the database instead of Hibernate's cache. */
    private void flushAndClear() {
        entityManager.flush();
        entityManager.clear();
    }

    private Instant queryInstant(String sql) {
        return jdbc.sql(sql).query(OffsetDateTime.class).single().toInstant();
    }
}
