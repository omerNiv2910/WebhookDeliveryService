package com.omerniv.webhookdelivery.service;

import com.omerniv.webhookdelivery.dao.EventsDao;
import com.omerniv.webhookdelivery.entities.Delivery;
import com.omerniv.webhookdelivery.entities.DeliveryEntry;
import com.omerniv.webhookdelivery.entities.Event;
import com.omerniv.webhookdelivery.exceptions.EventNotAcceptedException;
import com.omerniv.webhookdelivery.exceptions.EventNotFoundException;
import com.omerniv.webhookdelivery.exceptions.InvalidRequestException;
import com.omerniv.webhookdelivery.kafka.KafkaConfig;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletionException;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
public class EventsService {

    private static final int MAX_ID_LENGTH = 255;

    /** Slightly below Kafka's own limit of 1 MiB, which also counts the key and headers. */
    private static final int MAX_EVENT_BYTES = 1_000_000;

    private final EventsDao eventsDao;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final JsonMapper jsonMapper;

    public EventsService(EventsDao eventsDao, KafkaTemplate<String, String> kafkaTemplate, JsonMapper jsonMapper) {
        this.eventsDao = eventsDao;
        this.kafkaTemplate = kafkaTemplate;
        this.jsonMapper = jsonMapper;
    }

    /** Accepts the event by writing it to Kafka. Returns only after Kafka has confirmed the write. */
    public void submit(Event event) {
        validate(event);
        String message = toMessage(event);
        try {
            // With the id as key, copies of one event share a partition and are processed in order.
            kafkaTemplate.send(KafkaConfig.EVENTS_TOPIC, event.getId(), message).join();
        } catch (KafkaException | CompletionException e) {
            throw new EventNotAcceptedException(
                    "the event was not confirmed as stored, send it again with the same id", e);
        }
    }

    @Transactional(readOnly = true)
    public List<DeliveryEntry> findDeliveries(String eventId) {
        if (!eventsDao.exists(eventId)) {
            throw new EventNotFoundException("no event with id " + eventId);
        }
        return eventsDao.findDeliveries(eventId).stream()
                .map(EventsService::toEntry)
                .toList();
    }

    private static void validate(Event event) {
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

    /** Also rejects an event that is too large, because its size is known only once it is converted. */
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
