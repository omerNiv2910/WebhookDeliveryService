package com.omerniv.webhookdelivery.entities;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import org.hibernate.annotations.ColumnTransformer;
import org.hibernate.annotations.Generated;
import tools.jackson.databind.JsonNode;

/**
 * Something that happened, to be delivered to every subscriber of its type.
 * Also the request body of {@code POST /events} and the message in Kafka.
 */
@Entity
@Table(name = "events")
public class Event {

    /** Chosen by the caller, not generated, because it is the idempotency key. */
    @Id
    private String id;

    @Column(nullable = false)
    private String type;

    /** Any JSON value. The converter sends it as text, which PostgreSQL puts in a json column only with a cast. */
    @Convert(converter = JsonNodeConverter.class)
    @ColumnTransformer(write = "cast(? as json)")
    @Column(nullable = false)
    private JsonNode payload;

    /** Filled by the column default; null unless the event was persisted or loaded through JPA. Not part of the API. */
    @JsonIgnore
    @Generated
    @Column(nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    /** Required by JPA. */
    protected Event() {
    }

    @JsonCreator
    public Event(
            @JsonProperty("id") String id,
            @JsonProperty("type") String type,
            @JsonProperty("payload") JsonNode payload) {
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

    public JsonNode getPayload() {
        return payload;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
