package com.omerniv.webhookdelivery.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.util.UriComponentsBuilder;

// Not @Transactional: the service reads without a transaction, and one in the test would hide a problem with that.
@SpringBootTest
@ActiveProfiles("test")
class EventDeliveriesEndpointTests {

    private static final String EVENT_ID = "evt_123";

    // Postgres sorts these as text would; Java's UUID.compareTo is signed and would swap them.
    private static final UUID FIRST_SUBSCRIPTION_ID = UUID.fromString("7fffffff-0000-0000-0000-000000000000");
    private static final UUID SECOND_SUBSCRIPTION_ID = UUID.fromString("80000000-0000-0000-0000-000000000000");

    private final MockMvcTester mvc;
    private final JdbcClient jdbc;

    @Autowired
    EventDeliveriesEndpointTests(WebApplicationContext context, JdbcClient jdbc) {
        this.mvc = MockMvcTester.from(context);
        this.jdbc = jdbc;
    }

    /** Runs before each test too, in case an earlier run was killed before it could clean up. */
    @BeforeEach
    @AfterEach
    void emptyTables() {
        jdbc.sql("TRUNCATE events, subscriptions CASCADE").update();
    }

    @Test
    void deliveriesAreReturnedInTheExactDocumentedShape() {
        insertEvent(EVENT_ID);
        insertSubscription(FIRST_SUBSCRIPTION_ID);
        insertDelivery(EVENT_ID, FIRST_SUBSCRIPTION_ID, "pending", 2, "HTTP 503");

        assertOkWithExactBody(EVENT_ID, """
                {
                  "event_id": "evt_123",
                  "deliveries": [
                    {
                      "subscription_id": "7fffffff-0000-0000-0000-000000000000",
                      "status": "pending",
                      "attempts": 2,
                      "last_error": "HTTP 503"
                    }
                  ]
                }
                """);
    }

    @ParameterizedTest
    @ValueSource(strings = {"pending", "delivered", "failed"})
    void everyStatusIsReturnedInLowercase(String status) {
        insertEvent(EVENT_ID);
        insertSubscription(FIRST_SUBSCRIPTION_ID);
        insertDelivery(EVENT_ID, FIRST_SUBSCRIPTION_ID, status, 1, null);

        MvcTestResult result = getDeliveries(EVENT_ID);

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(result).bodyJson().extractingPath("$.deliveries[0].status").isEqualTo(status);
    }

    @Test
    void lastErrorIsNullWhenNoAttemptHasFailed() {
        insertEvent(EVENT_ID);
        insertSubscription(FIRST_SUBSCRIPTION_ID);
        insertDelivery(EVENT_ID, FIRST_SUBSCRIPTION_ID, "pending", 0, null);

        MvcTestResult result = getDeliveries(EVENT_ID);

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(result).bodyJson().extractingPath("$.deliveries[0]").asMap().containsEntry("last_error", null);
    }

    @Test
    void everySubscriberHasOneEntryOrderedBySubscriptionId() {
        insertEvent(EVENT_ID);
        insertSubscription(SECOND_SUBSCRIPTION_ID);
        insertSubscription(FIRST_SUBSCRIPTION_ID);
        // Inserted in reverse, so that insertion order alone would fail the test.
        insertDelivery(EVENT_ID, SECOND_SUBSCRIPTION_ID, "failed", 5, "HTTP 500");
        insertDelivery(EVENT_ID, FIRST_SUBSCRIPTION_ID, "delivered", 1, null);

        assertOkWithExactBody(EVENT_ID, """
                {
                  "event_id": "evt_123",
                  "deliveries": [
                    {
                      "subscription_id": "7fffffff-0000-0000-0000-000000000000",
                      "status": "delivered",
                      "attempts": 1,
                      "last_error": null
                    },
                    {
                      "subscription_id": "80000000-0000-0000-0000-000000000000",
                      "status": "failed",
                      "attempts": 5,
                      "last_error": "HTTP 500"
                    }
                  ]
                }
                """);
    }

    @Test
    void deliveriesOfOtherEventsAreNotIncluded() {
        insertEvent(EVENT_ID);
        insertEvent("evt_other");
        insertSubscription(FIRST_SUBSCRIPTION_ID);
        insertDelivery(EVENT_ID, FIRST_SUBSCRIPTION_ID, "pending", 2, "HTTP 503");
        insertDelivery("evt_other", FIRST_SUBSCRIPTION_ID, "failed", 5, "HTTP 500");

        assertOkWithExactBody(EVENT_ID, """
                {
                  "event_id": "evt_123",
                  "deliveries": [
                    {
                      "subscription_id": "7fffffff-0000-0000-0000-000000000000",
                      "status": "pending",
                      "attempts": 2,
                      "last_error": "HTTP 503"
                    }
                  ]
                }
                """);
    }

    @Test
    void eventWithoutDeliveriesReturnsAnEmptyList() {
        insertEvent(EVENT_ID);

        assertOkWithExactBody(EVENT_ID, """
                { "event_id": "evt_123", "deliveries": [] }
                """);
    }

    @Test
    void unknownEventIdIsNotFound() {
        insertEvent(EVENT_ID);
        insertSubscription(FIRST_SUBSCRIPTION_ID);
        insertDelivery(EVENT_ID, FIRST_SUBSCRIPTION_ID, "pending", 2, "HTTP 503");

        // The content type proves that the endpoint answered: a missing route is also a 404, but has no such body.
        assertThat(getDeliveries("evt_unknown"))
                .hasStatus(HttpStatus.NOT_FOUND)
                .hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
    }

    @ParameterizedTest
    @ValueSource(strings = {"evt.123", "evt.json", "evt:123", "evt 123", "evt;123", "evt%123"})
    void eventIdWithSpecialCharactersIsFoundAndReturnedUnchanged(String eventId) throws Exception {
        insertEvent(eventId);

        MvcTestResult result = getDeliveries(eventId);

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(returnedEventId(result)).isEqualTo(eventId);
    }

    private void assertOkWithExactBody(String eventId, String expectedBody) {
        MvcTestResult result = getDeliveries(eventId);
        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(result).bodyJson().isStrictlyEqualTo(expectedBody);
    }

    /** The id is encoded for the URL here, so callers pass it as it is stored. */
    private MvcTestResult getDeliveries(String eventId) {
        // Encoding before expanding also escapes ";" in the id, which uri(template, id) would leave as it is.
        URI uri = UriComponentsBuilder.fromPath("/events/{id}/deliveries").encode().buildAndExpand(eventId).toUri();
        return mvc.get().uri(uri).exchange();
    }

    /** Reads the body as UTF-8, the encoding of JSON, because the mock response assumes another one. */
    private static String returnedEventId(MvcTestResult result) throws UnsupportedEncodingException {
        return JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8), "$.event_id");
    }

    private void insertEvent(String id) {
        jdbc.sql("INSERT INTO events (id, type, payload) VALUES (?, 'order.created', '{}')")
                .param(id)
                .update();
    }

    private void insertSubscription(UUID id) {
        jdbc.sql("INSERT INTO subscriptions (id, url) VALUES (?, 'http://receiver:9000/hook/a')")
                .param(id)
                .update();
    }

    private void insertDelivery(String eventId, UUID subscriptionId, String status, int attempts, String lastError) {
        jdbc.sql("""
                        INSERT INTO deliveries (event_id, subscription_id, status, attempts, last_error)
                        VALUES (?, ?, ?, ?, ?)
                        """)
                .params(eventId, subscriptionId, status, attempts, lastError)
                .update();
    }
}
