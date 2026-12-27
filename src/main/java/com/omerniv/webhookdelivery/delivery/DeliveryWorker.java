package com.omerniv.webhookdelivery.delivery;

import com.omerniv.webhookdelivery.entities.ClaimedDelivery;
import com.omerniv.webhookdelivery.entities.DeliveryOutcome;
import com.omerniv.webhookdelivery.service.DeliveriesService;
import jakarta.annotation.PreDestroy;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import javax.sql.DataSource;
import org.postgresql.PGConnection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Sends due deliveries. One thread claims them, and each is sent on its own virtual thread,
 * so a slow subscriber holds up nobody else.
 */
@Component
@ConditionalOnProperty(name = "delivery.enabled", matchIfMissing = true) // most tests run without it
class DeliveryWorker {

    private static final Logger log = LoggerFactory.getLogger(DeliveryWorker.class);

    private static final long PAUSE_AFTER_ERROR_MS = 1000;

    private final DataSource dataSource;
    private final DeliveriesService deliveriesService;
    private final WebhookSender webhookSender;
    private final RetryPolicy retryPolicy;

    private volatile boolean running = true;

    DeliveryWorker(
            DataSource dataSource,
            DeliveriesService deliveriesService,
            WebhookSender webhookSender,
            RetryPolicy retryPolicy) {
        this.dataSource = dataSource;
        this.deliveriesService = deliveriesService;
        this.webhookSender = webhookSender;
        this.retryPolicy = retryPolicy;
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        Thread.ofPlatform().name("delivery-worker").daemon().start(this::run);
    }

    /** Requests still being sent are not awaited: like after a crash, their deliveries become due again. */
    @PreDestroy
    void stop() {
        running = false;
    }

    private void run() {
        while (running) {
            try (Connection connection = dataSource.getConnection()) {
                listenAndDeliver(connection);
            } catch (Throwable e) { // even an Error, because without this thread nothing would be delivered
                if (running) {
                    log.error("delivery worker failed, starting again: {}", e.toString());
                    pause();
                }
            }
        }
    }

    /**
     * The worker's main loop: starts the due deliveries, then sleeps until a notification arrives, the next delivery
     * is due or the maximum wait has passed. Throws if the connection fails, and run() then starts it again.
     */
    private void listenAndDeliver(Connection connection) throws SQLException {
        // The channel of DeliveriesDao.notifyWorkers.
        // Listen before the first claim, or a delivery saved between the two would be missed.
        try (Statement statement = connection.createStatement()) {
            statement.execute("LISTEN deliveries_due");
        }
        PGConnection notificationConnection = connection.unwrap(PGConnection.class);
        while (running) {
            // Before claiming: a retry that becomes due in between is then claimed or ends this wait, not missed.
            int waitMs = deliveriesService.millisUntilNextDue();
            startDueDeliveries();
            // Returns early on a notification.
            notificationConnection.getNotifications(waitMs);
        }
    }

    /** Claims the due deliveries and starts sending each one, without waiting for the results. */
    private void startDueDeliveries() {
        for (ClaimedDelivery delivery : deliveriesService.claimDueDeliveries()) {
            Thread.ofVirtual().start(() -> sendAndSaveOutcome(delivery));
        }
    }

    /**
     * Makes one attempt to send a claimed delivery, then saves whether it was delivered, will be retried or has failed.
     * Runs on the delivery's own virtual thread.
     */
    private void sendAndSaveOutcome(ClaimedDelivery delivery) {
        AttemptResult result = webhookSender.send(delivery);
        DeliveryOutcome outcome = retryPolicy.decideOutcome(result, delivery.attempts() + 1);
        try {
            deliveriesService.saveOutcome(delivery, outcome);
        } catch (RuntimeException e) {
            // Handled like a crash: if the outcome is missing, the delivery is due again when its claim expires.
            log.warn("outcome of event {} for subscription {} may not be saved, it may be sent again: {}",
                    delivery.eventId(), delivery.subscriptionId(), e.toString());
        }
    }

    private static void pause() {
        try {
            Thread.sleep(PAUSE_AFTER_ERROR_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
