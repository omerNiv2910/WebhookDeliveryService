package com.omerniv.webhookdelivery.dao;

import com.omerniv.webhookdelivery.entities.Delivery;
import com.omerniv.webhookdelivery.entities.Event;
import jakarta.persistence.EntityManager;
import java.util.List;
import org.springframework.stereotype.Repository;

@Repository
public class EventsDao {

    private final EntityManager entityManager;

    public EventsDao(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /** Returns false if the id is already saved. Uses SQL because persist would fail the transaction on a duplicate. */
    public boolean insertIfAbsent(Event event) {
        return entityManager.createNativeQuery("""
                        INSERT INTO events (id, type, payload)
                        VALUES (:id, :type, cast(:payload as json))
                        ON CONFLICT (id) DO NOTHING
                        """)
                .setParameter("id", event.getId())
                .setParameter("type", event.getType())
                .setParameter("payload", event.getPayload().toString())
                .executeUpdate() == 1;
    }

    /** One delivery per matching subscriber. The column defaults make each one pending and due now. */
    public void insertDeliveries(Event event) {
        entityManager.createNativeQuery("""
                        INSERT INTO deliveries (event_id, subscription_id)
                        SELECT :eventId, subscription_id FROM subscription_event_types WHERE event_type = :type
                        """)
                .setParameter("eventId", event.getId())
                .setParameter("type", event.getType())
                .executeUpdate();
    }

    public boolean exists(String eventId) {
        return entityManager.createQuery("select count(e) from Event e where e.id = :eventId", Long.class)
                .setParameter("eventId", eventId)
                .getSingleResult() > 0;
    }

    public List<Delivery> findDeliveries(String eventId) {
        return entityManager.createQuery(
                        "select d from Delivery d where d.id.eventId = :eventId order by d.id.subscriptionId",
                        Delivery.class)
                .setParameter("eventId", eventId)
                .getResultList();
    }
}
