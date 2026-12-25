package com.omerniv.webhookdelivery.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import org.hibernate.annotations.Generated;

/** Something that happened, to be delivered to every subscriber of its type. */
@Entity
@Table(name = "events")
public class Event {

    /** Chosen by the caller, not generated, because it is the idempotency key. */
    @Id
    private String id;

    @Column(nullable = false)
    private String type;

    /** The JSON as text, so that the database does not rewrite it. */
    @Column(nullable = false)
    private String payload;

    /** Filled by the column default, so it is null until the event is inserted. */
    @Generated
    @Column(nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    /** Required by JPA. */
    protected Event() {
    }

    public Event(String id, String type, String payload) {
        this.id = id;
        this.type = type;
        this.payload = payload;
    }

    public String getId() {
        return id;
    }

    public String getType() {
        return type;
    }

    public String getPayload() {
        return payload;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
