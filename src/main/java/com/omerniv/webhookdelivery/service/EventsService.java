package com.omerniv.webhookdelivery.service;

import com.omerniv.webhookdelivery.dao.EventsDao;
import com.omerniv.webhookdelivery.entities.Delivery;
import com.omerniv.webhookdelivery.entities.DeliveryEntry;
import com.omerniv.webhookdelivery.exceptions.EventNotFoundException;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EventsService {

    private final EventsDao eventsDao;

    public EventsService(EventsDao eventsDao) {
        this.eventsDao = eventsDao;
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

    private static DeliveryEntry toEntry(Delivery delivery) {
        return new DeliveryEntry(
                delivery.getId().subscriptionId(),
                delivery.getStatus(),
                delivery.getAttempts(),
                delivery.getLastError());
    }
}
