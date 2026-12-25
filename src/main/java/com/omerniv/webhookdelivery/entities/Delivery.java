package com.omerniv.webhookdelivery.entities;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapsId;
import jakarta.persistence.Table;
import java.time.Instant;

/** The delivery of one event to one subscriber, and how far it has got. */
@Entity
@Table(name = "deliveries")
public class Delivery {

    @EmbeddedId
    private DeliveryId id;

    @MapsId("eventId")
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "event_id")
    private Event event;

    @MapsId("subscriptionId")
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "subscription_id")
    private Subscriber subscriber;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private DeliveryStatus status;

    @Column(nullable = false)
    private int attempts;

    @Column(nullable = false)
    private Instant nextAttemptAt;

    private String lastError;

    /** Required by JPA. */
    protected Delivery() {
    }

    /** The subscriber must already be persisted, because its id is part of the key. */
    public Delivery(Event event, Subscriber subscriber, Instant nextAttemptAt) {
        this.id = new DeliveryId(event.getId(), subscriber.getId());
        this.event = event;
        this.subscriber = subscriber;
        this.status = DeliveryStatus.PENDING;
        this.nextAttemptAt = nextAttemptAt;
    }

    public DeliveryId getId() {
        return id;
    }

    public Event getEvent() {
        return event;
    }

    public Subscriber getSubscriber() {
        return subscriber;
    }

    public DeliveryStatus getStatus() {
        return status;
    }

    public int getAttempts() {
        return attempts;
    }

    public Instant getNextAttemptAt() {
        return nextAttemptAt;
    }

    /** Null while no attempt has failed. */
    public String getLastError() {
        return lastError;
    }
}
