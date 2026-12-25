package com.omerniv.webhookdelivery.dao;

import com.omerniv.webhookdelivery.entities.Subscriber;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;

@Repository
public class SubscriberDao {

    private final EntityManager entityManager;

    public SubscriberDao(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    public void save(Subscriber subscriber) {
        entityManager.persist(subscriber);
    }
}
