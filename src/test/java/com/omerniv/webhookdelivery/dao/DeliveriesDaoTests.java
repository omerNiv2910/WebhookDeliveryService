package com.omerniv.webhookdelivery.dao;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/** In one transaction now() stands still, so a due time relative to it stays on the same side of it. */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class DeliveriesDaoTests {

    private static final int MAX_WAIT_MS = 600_000;

    @Autowired
    private DeliveriesDao deliveriesDao;

    @Autowired
    private JdbcClient jdbc;

    @Test
    void waitIsTheMaximumWhenNothingIsDueLater() {
        assertThat(deliveriesDao.millisUntilNextDue(MAX_WAIT_MS)).isEqualTo(MAX_WAIT_MS);

        insertDelivery("pending", "-1 minute");
        insertDelivery("pending", "0 seconds");
        insertDelivery("delivered", "1 minute");
        insertDelivery("failed", "1 minute");

        assertThat(deliveriesDao.millisUntilNextDue(MAX_WAIT_MS)).isEqualTo(MAX_WAIT_MS);
    }

    @Test
    void waitLastsUntilTheEarliestLaterDeliveryUpToTheMaximum() {
        insertDelivery("pending", "1 hour");
        assertThat(deliveriesDao.millisUntilNextDue(MAX_WAIT_MS)).isEqualTo(MAX_WAIT_MS);

        insertDelivery("pending", "5 minutes");
        // The lower bound leaves a slow test run a minute.
        assertThat(deliveriesDao.millisUntilNextDue(MAX_WAIT_MS)).isBetween(240_000, 300_000);
    }

    /** The delivery is later than now(), but its due time has passed by the time the query runs. */
    @Test
    void waitIsNeverBelowOneMillisecond() {
        insertDelivery("pending", "1 microsecond");

        assertThat(deliveriesDao.millisUntilNextDue(MAX_WAIT_MS)).isEqualTo(1);
    }

    private void insertDelivery(String status, String dueIn) {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO events (id, type, payload) VALUES (?, 'order.created', '{}')")
                .param(id.toString())
                .update();
        jdbc.sql("INSERT INTO subscriptions (id, url) VALUES (?, 'http://receiver:9000/hook/a')")
                .param(id)
                .update();
        jdbc.sql("""
                        INSERT INTO deliveries (event_id, subscription_id, status, next_attempt_at)
                        VALUES (?, ?, ?, now() + ?::interval)
                        """)
                .params(id.toString(), id, status, dueIn)
                .update();
    }
}
