package com.omerniv.webhookdelivery.dao;

import com.omerniv.webhookdelivery.entities.ClaimedDelivery;
import com.omerniv.webhookdelivery.entities.DeliveryOutcome;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The deliveries table used as a queue. Uses JdbcClient, not the EntityManager, because it turns the rows
 * of UPDATE ... RETURNING directly into records. Joins the same transactions as the other DAOs.
 */
@Repository
public class DeliveriesDao {

    private final JdbcClient jdbcClient;

    public DeliveriesDao(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /** Wakes the delivery worker of every instance. Inside a transaction, only once it commits. */
    public void notifyWorkers() {
        jdbcClient.sql("NOTIFY deliveries_due").update();
    }

    /**
     * Claims every due delivery by moving its due time past the end of the attempt. If this process dies, the claim
     * expires and the delivery is due again. SKIP LOCKED lets two instances claim different rows at the same time.
     */
    public List<ClaimedDelivery> claimDueDeliveries(long claimDurationMs) {
        return jdbcClient.sql("""
                        WITH due AS (
                            SELECT event_id, subscription_id FROM deliveries
                            WHERE status = 'pending' AND next_attempt_at <= now()
                            FOR UPDATE SKIP LOCKED)
                        UPDATE deliveries d
                        SET next_attempt_at = now() + :claimDurationMs * interval '1 millisecond'
                        FROM due, events e, subscriptions s
                        WHERE d.event_id = due.event_id AND d.subscription_id = due.subscription_id
                          AND e.id = d.event_id AND s.id = d.subscription_id
                        RETURNING d.event_id, d.subscription_id, s.url, d.attempts, e.payload::text AS payload, s.secret
                        """)
                .param("claimDurationMs", claimDurationMs)
                .query(ClaimedDelivery.class)
                .list();
    }

    /**
     * How many milliseconds the worker can sleep before the next delivery is due, up to maxWaitMs.
     * At least 1, because 0 would make the worker wait forever. least() ignores the NULL of an empty queue.
     */
    public int millisUntilNextDue(int maxWaitMs) {
        return jdbcClient.sql("""
                        SELECT greatest(1, least(:maxWaitMs,
                            ceil(extract(epoch FROM min(next_attempt_at) - clock_timestamp()) * 1000)))
                        FROM deliveries
                        WHERE status = 'pending' AND next_attempt_at > now()
                        """)
                .param("maxWaitMs", maxWaitMs)
                .query(Integer.class)
                .single();
    }

    /**
     * Counts the attempt once, even if the claim expired and the delivery was sent twice. A late success is still
     * recorded while the delivery is pending, because the subscriber has the event. Delivered and failed are final.
     */
    public void saveOutcome(ClaimedDelivery delivery, DeliveryOutcome outcome) {
        jdbcClient.sql("""
                        UPDATE deliveries
                        SET status = :status, attempts = attempts + 1, last_error = coalesce(:lastError, last_error),
                            next_attempt_at = now() + :retryDelayMs * interval '1 millisecond'
                        WHERE event_id = :eventId AND subscription_id = :subscriptionId AND status = 'pending'
                          AND (attempts = :attemptsWhenClaimed OR :status = 'delivered')
                        """)
                .param("status", outcome.status().getValue())
                .param("lastError", outcome.lastError())
                .param("retryDelayMs", outcome.retryDelayMs())
                .param("eventId", delivery.eventId())
                .param("subscriptionId", delivery.subscriptionId())
                .param("attemptsWhenClaimed", delivery.attempts())
                .update();
    }
}
