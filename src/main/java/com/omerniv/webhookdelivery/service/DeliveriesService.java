package com.omerniv.webhookdelivery.service;

import com.omerniv.webhookdelivery.config.DeliveryProperties;
import com.omerniv.webhookdelivery.dao.DeliveriesDao;
import com.omerniv.webhookdelivery.entities.ClaimedDelivery;
import com.omerniv.webhookdelivery.entities.DeliveryOutcome;
import java.util.List;
import org.springframework.stereotype.Service;

/** Claims due deliveries for the worker and saves the outcomes of their attempts. */
@Service
public class DeliveriesService {

    /** Safety net: a missed notification delays a delivery by at most this long. */
    private static final int MAX_WAIT_MS = 5000;

    /**
     * Time to save the outcome of an attempt that used its whole timeout. Not below MAX_WAIT_MS, because the worker
     * works out its wait before claiming, so a new claim must not expire during that wait.
     */
    private static final long CLAIM_MARGIN_MS = 5000;

    private final DeliveriesDao deliveriesDao;
    private final long claimDurationMs;

    public DeliveriesService(DeliveriesDao deliveriesDao, DeliveryProperties delivery) {
        this.deliveriesDao = deliveriesDao;
        this.claimDurationMs = delivery.timeoutMs() + CLAIM_MARGIN_MS;
    }

    /** Claims every due delivery. If its attempt is never finished, the claim expires and it is due again. */
    public List<ClaimedDelivery> claimDueDeliveries() {
        return deliveriesDao.claimDueDeliveries(claimDurationMs);
    }

    /** Time until a retry is due or a claim expires, from 1 ms to the maximum wait. */
    public int millisUntilNextDue() {
        return deliveriesDao.millisUntilNextDue(MAX_WAIT_MS);
    }

    /**
     * Saves the outcome, then wakes the workers, because it may be a retry due before they would next wake.
     * Not transactional: PostgreSQL commits transactions that contain a NOTIFY one at a time.
     */
    public void saveOutcome(ClaimedDelivery delivery, DeliveryOutcome outcome) {
        deliveriesDao.saveOutcome(delivery, outcome);
        deliveriesDao.notifyWorkers();
    }
}
