package com.omerniv.webhookdelivery.service;

import com.omerniv.webhookdelivery.dao.DeliveriesDao;
import com.omerniv.webhookdelivery.dao.EventsDao;
import com.omerniv.webhookdelivery.entities.Delivery;
import com.omerniv.webhookdelivery.entities.DeliveryEntry;
import com.omerniv.webhookdelivery.entities.Event;
import com.omerniv.webhookdelivery.exceptions.EventNotAcceptedException;
import com.omerniv.webhookdelivery.exceptions.EventNotFoundException;
import com.omerniv.webhookdelivery.exceptions.InvalidRequestException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletionException;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
public class EventsService {

    public static final String EVENTS_TOPIC = "events";

    /** How long a GET waits for an accepted event that the listener has not saved yet. */
    private static final Duration MAX_SAVE_WAIT = Duration.ofSeconds(2);
    private static final Duration SAVE_CHECK_INTERVAL = Duration.ofMillis(100);

    private static final int MAX_ID_LENGTH = 255;

    /** Slightly below Kafka's own limit of 1 MiB, which also counts the key and headers. */
    private static final int MAX_EVENT_BYTES = 1_000_000;

    private final EventsDao eventsDao;
    private final DeliveriesDao deliveriesDao;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final JsonMapper jsonMapper;

    public EventsService(
            EventsDao eventsDao,
            DeliveriesDao deliveriesDao,
            KafkaTemplate<String, String> kafkaTemplate,
            JsonMapper jsonMapper) {
        this.eventsDao = eventsDao;
        this.deliveriesDao = deliveriesDao;
        this.kafkaTemplate = kafkaTemplate;
        this.jsonMapper = jsonMapper;
    }

    /** Accepts the event by writing it to Kafka. Returns only after Kafka has confirmed the write. */
    public void submit(Event event) {
        validate(event);
        String message = toMessage(event);
        try {
            // With the id as key, copies of one event share a partition and are processed in order.
            kafkaTemplate.send(EVENTS_TOPIC, event.getId(), message).join();
        } catch (KafkaException | CompletionException e) {
            throw new EventNotAcceptedException(
                    "the event was not confirmed as stored, send it again with the same id", e);
        }
    }

    /**
     * Saves an accepted event and its deliveries together, and wakes the workers.
     * Does nothing if the id is already saved.
     */
    @Transactional
    public void saveEventAndDeliveries(Event event) {
        validate(event);
        if (eventsDao.insertIfAbsent(event)) {
            eventsDao.insertDeliveries(event);
            deliveriesDao.notifyWorkers();
        }
    }

    // Not transactional: waiting must not hold a database connection.
    public List<DeliveryEntry> findDeliveries(String eventId) {
        waitUntilSaved(eventId);
        return eventsDao.findDeliveries(eventId).stream()
                .map(EventsService::toEntry)
                .toList();
    }

    /** A 202 means the event is in Kafka, so a GET right after it can arrive before the event is saved. */
    private void waitUntilSaved(String eventId) {
        long start = System.nanoTime();
        while (!eventsDao.exists(eventId)) {
            if (System.nanoTime() - start > MAX_SAVE_WAIT.toNanos()) {
                throw new EventNotFoundException("no event with id " + eventId);
            }
            try {
                Thread.sleep(SAVE_CHECK_INTERVAL);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted while waiting for event " + eventId, e);
            }
        }
    }

    private static void validate(Event event) {
        // The JSON value null is readable, but is not an event.
        if (event == null) {
            throw new InvalidRequestException("event is required");
        }
        String id = event.getId();
        if (id == null || id.isBlank()) {
            throw new InvalidRequestException("id is required");
        }
        if (!isUsableHeaderValue(id)) {
            throw new InvalidRequestException("id must be printable ASCII with no space at the start or end");
        }
        // PostgreSQL cannot index a very long id, and failing after the 202 would be too late.
        if (id.length() > MAX_ID_LENGTH) {
            throw new InvalidRequestException("id must not be longer than " + MAX_ID_LENGTH + " characters");
        }
        String type = event.getType();
        if (type == null || type.isBlank()) {
            throw new InvalidRequestException("type is required");
        }
        // PostgreSQL cannot store a NUL character, and failing after the 202 would be too late.
        if (type.contains("\0")) {
            throw new InvalidRequestException("type must not contain a NUL character");
        }
        // Only a missing payload is null here: an explicit JSON null arrives as a NullNode and is allowed.
        if (event.getPayload() == null) {
            throw new InvalidRequestException("payload is required");
        }
    }

    /** The id is sent in the X-Event-Id header, which would refuse or alter any other value. */
    private static boolean isUsableHeaderValue(String id) {
        return id.matches("\\p{Print}+") && id.equals(id.strip());
    }

    /**
     * Converts the event to JSON here rather than in a Kafka serializer, so that an event that is too large
     * is rejected before sending, and the application's mapper keeps payload numbers exact.
     */
    private String toMessage(Event event) {
        String message = jsonMapper.writeValueAsString(event);
        if (message.getBytes(StandardCharsets.UTF_8).length > MAX_EVENT_BYTES) {
            throw new InvalidRequestException("event must not be larger than 1 MB");
        }
        return message;
    }

    private static DeliveryEntry toEntry(Delivery delivery) {
        return new DeliveryEntry(
                delivery.getId().subscriptionId(),
                delivery.getStatus(),
                delivery.getAttempts(),
                delivery.getLastError());
    }
}
