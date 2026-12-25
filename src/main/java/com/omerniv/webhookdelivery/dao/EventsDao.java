package com.omerniv.webhookdelivery.dao;

import com.omerniv.webhookdelivery.entities.Delivery;
import jakarta.persistence.EntityManager;
import java.util.List;
import org.springframework.stereotype.Repository;

@Repository
public class EventsDao {

    private final EntityManager entityManager;

    public EventsDao(EntityManager entityManager) {
        this.entityManager = entityManager;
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
