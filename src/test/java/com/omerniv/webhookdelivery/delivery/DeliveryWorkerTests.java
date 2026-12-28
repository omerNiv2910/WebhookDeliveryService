package com.omerniv.webhookdelivery.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;

import com.omerniv.webhookdelivery.entities.ClaimedDelivery;
import com.omerniv.webhookdelivery.entities.DeliveryOutcome;
import com.omerniv.webhookdelivery.entities.DeliveryStatus;
import com.omerniv.webhookdelivery.entities.Event;
import com.omerniv.webhookdelivery.service.DeliveriesService;
import com.omerniv.webhookdelivery.service.EventsService;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.awaitility.core.ThrowingRunnable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.json.JsonMapper;

/** The running worker with a real database and an HTTP server that acts as the subscribers. */
@SpringBootTest(properties = {
        "delivery.enabled=true",
        "RETRY_BASE_DELAY_MS=100",
        "MAX_ATTEMPTS=3",
        "DELIVERY_TIMEOUT_MS=4000"})
@ActiveProfiles("test")
@DirtiesContext // stops the worker, which would otherwise run on during other test classes
class DeliveryWorkerTests {

    /** Below the worker's 5 s maximum wait, so that a missing wake-up fails the test. */
    private static final Duration TIMEOUT = Duration.ofSeconds(3);

    private static final String SECRET = "test-secret-0123456789";
    private static final String OTHER_SECRET = "other-secret-0123456789";

    // For event id evt_1 and payload {}. Computed with OpenSSL, so that a wrong formula cannot confirm itself.
    private static final String SIGNATURE =
            "sha256=df70a779fd8ba732082b21f17c56586e641e2561f5d2436c3fdd1c0cb36a1ae8";
    private static final String OTHER_SIGNATURE =
            "sha256=fabd1182dcf06781bd914a013f4f4f779466401bd3ebfa79d62695e2d24b27cb";

    /** {@code signature} is null if the request had no signature header. */
    private record Request(String path, String eventId, String signature, String body, long receivedAtNanos) {
    }

    private final EventsService eventsService;
    private final JdbcClient jdbc;
    private final JsonMapper jsonMapper;

    private final List<Request> requests = new CopyOnWriteArrayList<>();
    private final CountDownLatch heldResponses = new CountDownLatch(1);
    private HttpServer receiver;

    @MockitoSpyBean
    private DeliveriesService deliveriesService;

    @Autowired
    DeliveryWorkerTests(EventsService eventsService, JdbcClient jdbc, JsonMapper jsonMapper) {
        this.eventsService = eventsService;
        this.jdbc = jdbc;
        this.jsonMapper = jsonMapper;
    }

    /** Empties the tables here too, in case an earlier run was killed before it could clean up. */
    @BeforeEach
    void startReceiver() throws IOException {
        emptyTables();
        receiver = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        receiver.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        receiver.createContext("/", this::respond);
        receiver.start();
    }

    @AfterEach
    void cleanUp() {
        heldResponses.countDown();
        try {
            // Nothing may be sent or saved while the tables are emptied.
            await().atMost(Duration.ofSeconds(10)).until(() -> count("status = 'pending'") == 0);
        } finally {
            receiver.stop(0);
            emptyTables();
        }
    }

    @Test
    void savedEventIsDeliveredWithItsExactPayload() {
        subscribe("/ok");
        String payload = "{\"b\":1.00,\"a\":\"\\u0000é\"}";

        save("evt_1", "/ok", payload);

        awaitAsserted(() -> assertThat(deliveryOf("evt_1")).isEqualTo("delivered 1 null"));
        assertThat(requests).singleElement().satisfies(request -> {
            assertThat(request.eventId()).isEqualTo("evt_1");
            assertThat(request.body()).isEqualTo(payload);
        });
    }

    @Test
    void failedAttemptIsRetriedUntilMaxAttempts() {
        subscribe("/fail");
        subscribe("/fail-once");

        save("evt_fails", "/fail", "{}");
        save("evt_recovers", "/fail-once", "{}");

        awaitAsserted(() -> assertThat(deliveryOf("evt_fails")).isEqualTo("failed 3 HTTP 503"));
        awaitAsserted(() -> assertThat(deliveryOf("evt_recovers")).isEqualTo("delivered 2 HTTP 503"));
        List<Request> attempts = requestsTo("/fail");
        assertThat(attempts).hasSize(3);
        assertThat(waitBefore(attempts, 1)).isGreaterThanOrEqualTo(Duration.ofMillis(100));
        assertThat(waitBefore(attempts, 2)).isGreaterThanOrEqualTo(Duration.ofMillis(200));
    }

    @Test
    void retriedDeliveryHasTheSameSignatureOnEveryAttempt() {
        subscribe("/fail-once", "/fail-once", SECRET);

        save("evt_1", "/fail-once", "{}");

        awaitAsserted(() -> assertThat(deliveryOf("evt_1")).isEqualTo("delivered 2 HTTP 503"));
        assertThat(requests).extracting(Request::signature).containsExactly(SIGNATURE, SIGNATURE);
    }

    @Test
    void eachSubscribersDeliveryIsSignedWithItsOwnSecretOrNotAtAll() {
        subscribe("/first", "shared", SECRET);
        subscribe("/second", "shared", OTHER_SECRET);
        subscribe("/unsigned", "shared", null);

        save("evt_1", "shared", "{}");

        awaitAsserted(() -> assertThat(count("status = 'delivered' AND attempts = 1")).isEqualTo(3));
        assertThat(requests).extracting(Request::path, Request::signature).containsExactlyInAnyOrder(
                tuple("/first", SIGNATURE),
                tuple("/second", OTHER_SIGNATURE),
                tuple("/unsigned", null));
    }

    /** Claiming takes longer than the retry delay here, so the retry becomes due while the worker is claiming. */
    @Test
    void retryThatBecomesDueDuringAClaimIsNotMissed() {
        doAnswer(call -> {
            Object claimed = call.callRealMethod();
            Thread.sleep(300);
            return claimed;
        }).when(deliveriesService).claimDueDeliveries();
        subscribe("/fail-once");

        save("evt_1", "/fail-once", "{}");

        awaitAsserted(() -> assertThat(deliveryOf("evt_1")).isEqualTo("delivered 2 HTTP 503"));
    }

    @Test
    void slowSubscriberWithABacklogDelaysNobody() {
        UUID slowSubscriptionId = subscribe("/slow");
        subscribe("/ok");
        // One statement, so the worker finds the whole backlog at once.
        jdbc.sql("""
                WITH new_events AS (
                    INSERT INTO events (id, type, payload)
                    SELECT 'evt_' || i, '/slow', '{}' FROM generate_series(1, 40) i RETURNING id)
                INSERT INTO deliveries (event_id, subscription_id) SELECT id, ? FROM new_events
                """).param(slowSubscriptionId).update();
        notifyWorker();
        awaitAsserted(() -> assertThat(requestsTo("/slow")).hasSize(40));

        save("evt_other", "/ok", "{}");

        awaitAsserted(() -> assertThat(deliveryOf("evt_other")).isEqualTo("delivered 1 null"));
        assertThat(count("status = 'pending' AND attempts = 0")).isEqualTo(40);
        heldResponses.countDown();
        awaitAsserted(() -> assertThat(count("status = 'delivered' AND attempts = 1")).isEqualTo(41));
        assertThat(requestsTo("/slow")).extracting(Request::eventId).hasSize(40).doesNotHaveDuplicates();
    }

    @Test
    void onlyTheDueDeliveryOfAnEventIsClaimed() {
        UUID dueSubscriptionId = subscribe("/due");
        UUID laterSubscriptionId = subscribe("/later");
        jdbc.sql("INSERT INTO events (id, type, payload) VALUES ('evt_1', 'other', '{}')").update();
        jdbc.sql("""
                INSERT INTO deliveries (event_id, subscription_id, next_attempt_at)
                VALUES ('evt_1', ?, now()), ('evt_1', ?, '2100-01-01Z')
                """).params(dueSubscriptionId, laterSubscriptionId).update();

        notifyWorker();

        awaitAsserted(() -> assertThat(count("status = 'delivered'")).isEqualTo(1));
        assertThat(count("status = 'pending' AND attempts = 0 AND next_attempt_at = '2100-01-01Z'")).isEqualTo(1);
        assertThat(requests).singleElement().extracting(Request::path).isEqualTo("/due");

        // Clean-up waits until nothing is pending.
        makePendingDeliveriesDue();
        awaitAsserted(() -> assertThat(count("status = 'delivered'")).isEqualTo(2));
    }

    /** What a crash between sending and saving leaves behind: a claimed delivery without an outcome. */
    @Test
    void deliveryWithoutASavedOutcomeIsSentAgainWhenItsClaimExpires() {
        doNothing().doCallRealMethod().when(deliveriesService).saveOutcome(any(), any());
        subscribe("/ok");

        save("evt_1", "/ok", "{}");

        awaitAsserted(() -> assertThat(requestsTo("/ok")).hasSize(1));
        // The timeout of 4 s plus the margin of 5 s.
        assertThat(count("status = 'pending' AND next_attempt_at BETWEEN now() AND now() + interval '9 seconds'"))
                .isEqualTo(1);
        makePendingDeliveriesDue(); // instead of waiting for the claim to expire
        awaitAsserted(() -> assertThat(deliveryOf("evt_1")).isEqualTo("delivered 1 null"));
        assertThat(requestsTo("/ok")).hasSize(2);
    }

    @Test
    void attemptSavedTwiceIsCountedOnceAndALateSuccessIsRecorded() {
        UUID subscriptionId = subscribe("/unused");
        jdbc.sql("INSERT INTO events (id, type, payload) VALUES ('evt_1', 'other', '{}')").update();
        // Due in an hour, so that the running worker leaves it alone.
        jdbc.sql("""
                INSERT INTO deliveries (event_id, subscription_id, next_attempt_at)
                VALUES ('evt_1', ?, now() + interval '1 hour')
                """).param(subscriptionId).update();
        var claimed = new ClaimedDelivery("evt_1", subscriptionId, "unused", 0, "{}", null);
        var retry = new DeliveryOutcome(DeliveryStatus.PENDING, "HTTP 503", 3_600_000);

        deliveriesService.saveOutcome(claimed, retry);
        deliveriesService.saveOutcome(claimed, retry);
        assertThat(deliveryOf("evt_1")).isEqualTo("pending 1 HTTP 503");

        var success = new DeliveryOutcome(DeliveryStatus.DELIVERED, null, 0);
        deliveriesService.saveOutcome(claimed, success);
        deliveriesService.saveOutcome(claimed, success);
        assertThat(deliveryOf("evt_1")).isEqualTo("delivered 2 HTTP 503");
    }

    private void respond(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        requests.add(new Request(
                path,
                exchange.getRequestHeaders().getFirst("X-Event-Id"),
                exchange.getRequestHeaders().getFirst("X-Webhook-Signature"),
                body,
                System.nanoTime()));
        if (path.equals("/slow")) {
            try {
                heldResponses.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        boolean fails = path.equals("/fail") || (path.equals("/fail-once") && requestsTo(path).size() == 1);
        exchange.sendResponseHeaders(fails ? 503 : 200, -1);
        exchange.close();
    }

    private List<Request> requestsTo(String path) {
        return requests.stream().filter(request -> request.path().equals(path)).toList();
    }

    private static Duration waitBefore(List<Request> attempts, int index) {
        return Duration.ofNanos(
                attempts.get(index).receivedAtNanos() - attempts.get(index - 1).receivedAtNanos());
    }

    /** The path is also the event type, so each subscriber gets only its own events. */
    private UUID subscribe(String path) {
        return subscribe(path, path, null);
    }

    private UUID subscribe(String path, String eventType, String secret) {
        UUID id = UUID.randomUUID();
        String url = "http://127.0.0.1:" + receiver.getAddress().getPort() + path;
        jdbc.sql("INSERT INTO subscriptions (id, url, secret) VALUES (?, ?, ?)").params(id, url, secret).update();
        jdbc.sql("INSERT INTO subscription_event_types (event_type, subscription_id) VALUES (?, ?)")
                .params(eventType, id)
                .update();
        return id;
    }

    private void save(String eventId, String type, String payload) {
        eventsService.saveEventAndDeliveries(new Event(eventId, type, jsonMapper.readTree(payload)));
    }

    private void makePendingDeliveriesDue() {
        jdbc.sql("UPDATE deliveries SET next_attempt_at = now() WHERE status = 'pending'").update();
        notifyWorker();
    }

    private void notifyWorker() {
        jdbc.sql("NOTIFY deliveries_due").update();
    }

    /** Status, attempts and last error, such as "failed 3 HTTP 503". */
    private String deliveryOf(String eventId) {
        return jdbc.sql("""
                        SELECT concat_ws(' ', status, attempts, coalesce(last_error, 'null'))
                        FROM deliveries WHERE event_id = ?
                        """)
                .param(eventId)
                .query(String.class)
                .single();
    }

    private int count(String condition) {
        return jdbc.sql("SELECT count(*) FROM deliveries WHERE " + condition).query(Integer.class).single();
    }

    private static void awaitAsserted(ThrowingRunnable assertion) {
        await().atMost(TIMEOUT).untilAsserted(assertion);
    }

    private void emptyTables() {
        jdbc.sql("TRUNCATE events, subscriptions CASCADE").update();
    }
}
