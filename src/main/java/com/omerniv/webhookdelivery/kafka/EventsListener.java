package com.omerniv.webhookdelivery.kafka;

import com.omerniv.webhookdelivery.entities.Event;
import com.omerniv.webhookdelivery.exceptions.UnreadableEventException;
import com.omerniv.webhookdelivery.service.EventsService;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** Saves each accepted event. A message counts as read only once it is saved or in the dead-letter topic. */
@Component
public class EventsListener {

    /** Also the consumer group, so all instances of the service share the events. */
    private static final String LISTENER_ID = "events-listener";

    private final EventsService eventsService;
    private final JsonMapper jsonMapper;
    private final KafkaListenerEndpointRegistry listenerRegistry;

    /** Spring passes in the application's mapper, because a default one would round decimals. */
    EventsListener(
            EventsService eventsService, JsonMapper jsonMapper, KafkaListenerEndpointRegistry listenerRegistry) {
        this.eventsService = eventsService;
        this.jsonMapper = jsonMapper;
        this.listenerRegistry = listenerRegistry;
    }

    /** True once Kafka has assigned partitions, so accepted events are being saved. */
    public boolean isReady() {
        return !listenerRegistry.getListenerContainer(LISTENER_ID).getAssignedPartitions().isEmpty();
    }

    @KafkaListener(id = LISTENER_ID, topics = EventsService.EVENTS_TOPIC)
    void onEvent(ConsumerRecord<String, String> message) {
        eventsService.saveEventAndDeliveries(parseMessageToEvent(message.value()));
    }

    private Event parseMessageToEvent(String text) {
        if (text == null) {
            throw new UnreadableEventException("message is empty");
        }
        try {
            return jsonMapper.readValue(text, Event.class);
        } catch (JacksonException e) {
            // Without the cause: its message quotes the text, and payloads must stay out of the logs.
            throw new UnreadableEventException("message is not a readable event");
        }
    }
}
