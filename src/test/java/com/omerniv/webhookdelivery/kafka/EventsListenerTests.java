package com.omerniv.webhookdelivery.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.jayway.jsonpath.JsonPath;
import com.omerniv.webhookdelivery.KafkaIntegrationTest;
import com.omerniv.webhookdelivery.TopicReader;
import com.omerniv.webhookdelivery.config.RetryProperties;
import com.omerniv.webhookdelivery.dao.EventsDao;
import com.omerniv.webhookdelivery.entities.Event;
import java.io.UnsupportedEncodingException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.context.WebApplicationContext;

/**
 * The running listener with a real Kafka and database. Each test uses its own event ids, because messages stay in the
 * topic, and waits for its last message, so that nothing is saved while the tables are emptied.
 */
@KafkaIntegrationTest
@TestPropertySource(properties = {
        "spring.kafka.listener.auto-startup=true",
        "RETRY_BASE_DELAY_MS=10",
        "MAX_ATTEMPTS=3"})
@DirtiesContext // stops the listener, which would otherwise run on during other test classes
@ExtendWith(OutputCaptureExtension.class)
class EventsListenerTests {

    private static final Duration TIMEOUT = Duration.ofSeconds(20);

    private final MockMvcTester mvc;
    private final JdbcClient jdbc;
    private final EmbeddedKafkaBroker broker;
    private final KafkaTemplate<String, String> kafkaTemplate;

    @MockitoSpyBean
    private EventsDao eventsDao;

    @Autowired
    EventsListenerTests(
            WebApplicationContext context,
            JdbcClient jdbc,
            EmbeddedKafkaBroker broker,
            KafkaTemplate<String, String> kafkaTemplate) {
        this.mvc = MockMvcTester.from(context);
        this.jdbc = jdbc;
        this.broker = broker;
        this.kafkaTemplate = kafkaTemplate;
    }

    /** Runs before each test too, in case an earlier run was killed before it could clean up. */
    @BeforeEach
    @AfterEach
    void emptyTables() {
        jdbc.sql("TRUNCATE events, subscriptions CASCADE").update();
    }

    @Test
    void retrySettingsAreReadFromTheDocumentedVariables(@Autowired RetryProperties retry) {
        assertThat(retry).isEqualTo(new RetryProperties(10, 3));
    }

    @Test
    void postedEventCreatesOnePendingDeliveryPerMatchingSubscriber() throws Exception {
        String firstSubscriptionId = subscribe("order.created");
        String secondSubscriptionId = subscribe("order.created");
        subscribe("order.paid");
        String payload = "{\"b\":1.00,\"a\":1E+400,\"text\":\"\\u0000\"}";

        assertThat(post(event("evt_matching", "order.created", payload))).hasStatus(HttpStatus.ACCEPTED);
        assertThat(post(event("evt_unmatched", "order.unknown", "{}"))).hasStatus(HttpStatus.ACCEPTED);

        awaitSaved("evt_matching");
        assertThat(getDeliveries("evt_matching")).bodyJson().isLenientlyEqualTo("""
                {
                  "event_id": "evt_matching",
                  "deliveries": [
                    { "subscription_id": "%s", "status": "pending", "attempts": 0, "last_error": null },
                    { "subscription_id": "%s", "status": "pending", "attempts": 0, "last_error": null }
                  ]
                }
                """.formatted(firstSubscriptionId, secondSubscriptionId));
        assertThat(savedPayload("evt_matching")).isEqualTo(payload);
        awaitSaved("evt_unmatched");
        assertThat(getDeliveries("evt_unmatched")).bodyJson().isStrictlyEqualTo("""
                { "event_id": "evt_unmatched", "deliveries": [] }
                """);
    }

    @Test
    void getWaitsUntilTheEventIsSaved() {
        jdbc.sql("INSERT INTO events (id, type, payload) VALUES ('evt_late', 'order.created', '{}')").update();
        // The first check does not find the event, as if the listener had not saved it yet.
        doReturn(false).doCallRealMethod().when(eventsDao).exists("evt_late");

        assertThat(getDeliveries("evt_late")).hasStatus(HttpStatus.OK);
        verify(eventsDao, times(2)).exists("evt_late");
    }

    @Test
    void resubmittedIdChangesNothing() throws Exception {
        String subscriptionId = subscribe("order.created");
        String original = event("evt_repeated", "order.created", "\"original\"");

        List<CompletableFuture<MvcTestResult>> copies = Stream.generate(
                        () -> CompletableFuture.supplyAsync(() -> post(original)))
                .limit(10)
                .toList();
        assertThat(copies).allSatisfy(copy -> assertThat(copy.join()).hasStatus(HttpStatus.ACCEPTED));
        awaitSaved("evt_repeated");
        // This subscriber would get a delivery if a later copy were treated as a new event.
        subscribe("order.created");
        String changed = event("evt_repeated", "order.created", "\"changed\"");
        assertThat(post(changed)).hasStatus(HttpStatus.ACCEPTED);
        // Once an event behind the last copy is saved, every copy has been processed.
        int partition = kafkaTemplate.send("events", "evt_repeated", changed).join().getRecordMetadata().partition();
        send(partition, "evt_after_copies", event("evt_after_copies", "order.paid", "{}"));
        awaitSaved("evt_after_copies");

        assertThat(savedPayload("evt_repeated")).isEqualTo("\"original\"");
        List<String> deliveries = jdbc.sql("SELECT subscription_id::text FROM deliveries WHERE event_id = ?")
                .param("evt_repeated")
                .query(String.class)
                .list();
        assertThat(deliveries).containsExactly(subscriptionId);
        assertThat(deadLetters("evt_repeated")).isEmpty();
    }

    @Test
    void eventIsSavedWhenALaterAttemptSucceeds() {
        doThrow(new CannotAcquireLockException("locked"))
                .doThrow(new DataIntegrityViolationException("refused"))
                .doCallRealMethod()
                .when(eventsDao).insertIfAbsent(eventWithId("evt_recovers"));

        send(0, "evt_recovers", event("evt_recovers", "order.created", "{}"));

        awaitSaved("evt_recovers");
        verify(eventsDao, times(3)).insertIfAbsent(eventWithId("evt_recovers"));
        assertThat(deadLetters("evt_recovers")).isEmpty();
    }

    @Test
    void eventGoesToTheDeadLetterTopicAfterMaxAttempts(CapturedOutput output) {
        // A fourth attempt would succeed, so one attempt too many would save the event.
        doThrow(new CannotAcquireLockException("locked"))
                .doThrow(new DataIntegrityViolationException("refused"))
                .doThrow(new CannotAcquireLockException("locked"))
                .doCallRealMethod()
                .when(eventsDao).insertIfAbsent(eventWithId("evt_fails"));
        String failing = event("evt_fails", "order.created", "\"private payload\"");

        send(0, "evt_fails", failing);
        send(0, "evt_next", event("evt_next", "order.created", "{}"));

        awaitSaved("evt_next");
        verify(eventsDao, times(3)).insertIfAbsent(eventWithId("evt_fails"));
        assertThat(isSaved("evt_fails")).isFalse();
        assertThat(deadLetters("evt_fails")).containsExactly(failing);
        assertThat(output).contains("event evt_fails was not saved, attempt 3 of 3");
        assertThat(output).doesNotContain("private payload");

        // Submitted again, now that saving works.
        assertThat(post(failing)).hasStatus(HttpStatus.ACCEPTED);
        awaitSaved("evt_fails");
    }

    @Test
    void unreadableMessagesGoToTheDeadLetterTopicWithoutRetry(CapturedOutput output) {
        String withoutId = "{\"type\":\"order.created\",\"payload\":\"private payload\"}";

        send(0, "bad_malformed", "{ private payload");
        send(0, "bad_empty", "");
        send(0, "bad_missing", null);
        send(0, "bad_null", "null");
        send(0, "bad_invalid", withoutId);
        send(0, "evt_after_bad", event("evt_after_bad", "order.created", "{}"));

        awaitSaved("evt_after_bad");
        assertThat(deadLetters("bad_malformed")).containsExactly("{ private payload");
        assertThat(deadLetters("bad_empty")).containsExactly("");
        assertThat(deadLetters("bad_missing")).containsExactly((String) null);
        assertThat(deadLetters("bad_null")).containsExactly("null");
        assertThat(deadLetters("bad_invalid")).containsExactly(withoutId);
        assertThat(output).contains("event bad_malformed was not saved, attempt 1");
        assertThat(output).doesNotContainPattern("event bad_\\w+ was not saved, attempt 2");
        assertThat(output).doesNotContain("private payload");
    }

    @Test
    void healthIsOkOnceTheListenerIsReady() {
        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(mvc.get().uri("/health"))
                .hasStatus(HttpStatus.OK)
                .hasContentType(MediaType.APPLICATION_JSON)
                .bodyJson().isStrictlyEqualTo("""
                        { "status": "ok" }
                        """));
    }

    private static String event(String id, String type, String payload) {
        return """
                {"id":"%s","type":"%s","payload":%s}""".formatted(id, type, payload);
    }

    /** Also accepts null, which Mockito passes to it while a call is being stubbed. */
    private static Event eventWithId(String id) {
        return argThat(event -> event != null && id.equals(event.getId()));
    }

    private String subscribe(String eventType) throws UnsupportedEncodingException {
        MvcTestResult result = mvc.post().uri("/subscriptions").contentType(MediaType.APPLICATION_JSON).content("""
                { "url": "http://receiver:9000/hook/a", "event_types": ["%s"] }
                """.formatted(eventType)).exchange();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.id");
    }

    private MvcTestResult post(String body) {
        return mvc.post().uri("/events").contentType(MediaType.APPLICATION_JSON).content(body).exchange();
    }

    /** Writes to a chosen partition, because only messages in one partition are processed in order. */
    private void send(int partition, String key, String message) {
        kafkaTemplate.send("events", partition, key, message).join();
    }

    private MvcTestResult getDeliveries(String eventId) {
        return mvc.get().uri("/events/{id}/deliveries", eventId).exchange();
    }

    private void awaitSaved(String eventId) {
        await().atMost(TIMEOUT).until(() -> isSaved(eventId));
    }

    private boolean isSaved(String eventId) {
        return jdbc.sql("SELECT count(*) FROM events WHERE id = ?").param(eventId).query(Integer.class).single() == 1;
    }

    private String savedPayload(String eventId) {
        return jdbc.sql("SELECT payload::text FROM events WHERE id = ?").param(eventId).query(String.class).single();
    }

    private List<String> deadLetters(String key) {
        return TopicReader.messagesWithKey(broker, "events-dlt", key);
    }
}
