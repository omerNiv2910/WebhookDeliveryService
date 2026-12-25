package com.omerniv.webhookdelivery.entities;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * A receiver's URL and the event types it wants delivered there.
 * Stored as a subscription: its id is the {@code subscription_id} in the API and the tables.
 */
@Entity
@Table(name = "subscriptions")
public class Subscriber {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false)
    private String url;

    @ElementCollection
    @CollectionTable(name = "subscription_event_types", joinColumns = @JoinColumn(name = "subscription_id"))
    @Column(name = "event_type", nullable = false)
    private Set<String> eventTypes;

    /** Required by JPA. */
    protected Subscriber() {
    }

    public Subscriber(String url, Set<String> eventTypes) {
        this.url = url;
        this.eventTypes = new HashSet<>(eventTypes);
    }

    /** Null until the subscriber is persisted. */
    public UUID getId() {
        return id;
    }

    public String getUrl() {
        return url;
    }

    public Set<String> getEventTypes() {
        return Collections.unmodifiableSet(eventTypes);
    }
}
