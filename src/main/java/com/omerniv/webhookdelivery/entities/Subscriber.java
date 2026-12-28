package com.omerniv.webhookdelivery.entities;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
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
 * Also the request body of {@code POST /subscriptions}.
 */
@Entity
@Table(name = "subscriptions")
public class Subscriber {

    /** Read-only in JSON, so an id sent by a caller is ignored. If it were set, persist would fail. */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false)
    private String url;

    @ElementCollection
    @CollectionTable(name = "subscription_event_types", joinColumns = @JoinColumn(name = "subscription_id"))
    @Column(name = "event_type", nullable = false)
    private Set<String> eventTypes;

    /** Signs this subscription's deliveries. Null means they are not signed. Must not be logged or returned. */
    private String secret;

    /** Required by JPA. */
    protected Subscriber() {
    }

    @JsonCreator
    public Subscriber(
            @JsonProperty("url") String url,
            @JsonProperty("event_types") Set<String> eventTypes,
            @JsonProperty("secret") String secret) {
        this.url = url;
        // A missing event_types becomes empty, so that SubscriberService rejects both the same way.
        this.eventTypes = eventTypes == null ? new HashSet<>() : new HashSet<>(eventTypes);
        this.secret = secret;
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

    public String getSecret() {
        return secret;
    }
}
