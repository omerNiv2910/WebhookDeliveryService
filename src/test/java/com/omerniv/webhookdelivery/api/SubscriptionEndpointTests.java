package com.omerniv.webhookdelivery.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import java.io.UnsupportedEncodingException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.context.WebApplicationContext;

// Not @Transactional: a test transaction would hide a missing one in the service.
@SpringBootTest
@ActiveProfiles("test")
class SubscriptionEndpointTests {

    private final MockMvcTester mvc;
    private final JdbcClient jdbc;

    @Autowired
    SubscriptionEndpointTests(WebApplicationContext context, JdbcClient jdbc) {
        this.mvc = MockMvcTester.from(context);
        this.jdbc = jdbc;
    }

    /** Runs before each test too, in case an earlier run was killed before it could clean up. */
    @BeforeEach
    @AfterEach
    void emptyTables() {
        jdbc.sql("TRUNCATE subscriptions CASCADE").update();
    }

    @Test
    void registeringASubscriberReturnsOnlyItsIdAndStoresItsUrlAndEventTypes() throws Exception {
        MvcTestResult result = post("""
                { "url": "http://receiver:9000/hook/a", "event_types": ["order.created", "order.paid"] }
                """);

        assertThat(result).hasStatus(HttpStatus.CREATED);
        assertThat(result).bodyJson().extractingPath("$").asMap().containsOnlyKeys("id");
        UUID id = returnedId(result);
        assertThat(storedSubscriptions()).containsExactly(Map.of("id", id, "url", "http://receiver:9000/hook/a"));
        assertThat(storedEventTypes()).containsExactlyInAnyOrder(
                Map.of("subscription_id", id, "event_type", "order.created"),
                Map.of("subscription_id", id, "event_type", "order.paid"));
    }

    @Test
    void receiverUrlWithAQueryStringIsStoredUnchanged() throws Exception {
        assertAcceptedAndStoredUnchanged("http://receiver:9000/hook/b?fail_times=2");
    }

    @Test
    void urlSchemeIsCaseInsensitive() throws Exception {
        assertAcceptedAndStoredUnchanged("HTTP://receiver:9000/hook/a");
    }

    @Test
    void highestPortIsAccepted() throws Exception {
        assertAcceptedAndStoredUnchanged("http://receiver:65535/hook/a");
    }

    @Test
    void repeatedEventTypesAreStoredOnce() throws Exception {
        UUID id = register("""
                { "url": "http://receiver:9000/hook/a", "event_types": ["order.created", "order.created"] }
                """);

        assertThat(storedEventTypes())
                .containsExactly(Map.of("subscription_id", id, "event_type", "order.created"));
    }

    @Test
    void unknownFieldsIncludingAnIdAreIgnored() throws Exception {
        UUID callersId = UUID.randomUUID();

        UUID id = register("""
                {
                  "id": "%s",
                  "unknown": true,
                  "url": "http://receiver:9000/hook/a",
                  "event_types": ["order.created"]
                }
                """.formatted(callersId));

        assertThat(id).isNotEqualTo(callersId);
        assertThat(storedSubscriptions()).containsExactly(Map.of("id", id, "url", "http://receiver:9000/hook/a"));
    }

    @Test
    void registeringTheSameSubscriberTwiceCreatesTwoSubscriptions() throws Exception {
        String body = """
                { "url": "http://receiver:9000/hook/a", "event_types": ["order.created"] }
                """;

        UUID firstId = register(body);
        UUID secondId = register(body);

        assertThat(firstId).isNotEqualTo(secondId);
        assertThat(storedSubscriptions()).extracting(row -> row.get("id"))
                .containsExactlyInAnyOrder(firstId, secondId);
        assertThat(storedEventTypes()).extracting(row -> row.get("subscription_id"))
                .containsExactlyInAnyOrder(firstId, secondId);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            url missing                | { "event_types": ["order.created"] }
            url null                   | { "url": null, "event_types": ["order.created"] }
            url blank                  | { "url": " ", "event_types": ["order.created"] }
            url malformed              | { "url": "not a url", "event_types": ["order.created"] }
            url not http               | { "url": "ftp://x/a", "event_types": ["order.created"] }
            url without scheme         | { "url": "receiver:9000/a", "event_types": ["order.created"] }
            url without host           | { "url": "http://", "event_types": ["order.created"] }
            url port too high          | { "url": "http://receiver:65536/a", "event_types": ["order.created"] }
            event_types missing        | { "url": "http://receiver:9000/a" }
            event_types null           | { "url": "http://receiver:9000/a", "event_types": null }
            event_types empty          | { "url": "http://receiver:9000/a", "event_types": [] }
            event_types with null      | { "url": "http://receiver:9000/a", "event_types": ["order.created", null] }
            event_types with blank     | { "url": "http://receiver:9000/a", "event_types": ["order.created", " "] }
            """)
    void invalidSubscriberIsRejectedAndNotStored(String description, String body) {
        assertRejectedAndNotStored(body);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            empty body                 | ''
            malformed JSON             | { "url": "http://receiver:9000/a", "event_types": ["order.created"]
            JSON null                  | null
            JSON array                 | []
            event_types a string       | { "url": "http://receiver:9000/a", "event_types": "a" }
            event_types empty string   | { "url": "http://receiver:9000/a", "event_types": "" }
            event_types an object      | { "url": "http://receiver:9000/a", "event_types": {} }
            event_types nested         | { "url": "http://receiver:9000/a", "event_types": [["order.created"]] }
            url an object              | { "url": {}, "event_types": ["order.created"] }
            """)
    void unreadableBodyIsRejectedAndNotStored(String description, String body) {
        assertRejectedAndNotStored(body);
    }

    private void assertAcceptedAndStoredUnchanged(String url) throws UnsupportedEncodingException {
        UUID id = register("""
                { "url": "%s", "event_types": ["order.created"] }
                """.formatted(url));

        assertThat(storedSubscriptions()).containsExactly(Map.of("id", id, "url", url));
    }

    private void assertRejectedAndNotStored(String body) {
        assertThat(post(body)).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(storedSubscriptions()).isEmpty();
        assertThat(storedEventTypes()).isEmpty();
    }

    /** Registers a valid subscriber and returns the id from the response. */
    private UUID register(String body) throws UnsupportedEncodingException {
        MvcTestResult result = post(body);
        assertThat(result).hasStatus(HttpStatus.CREATED);
        return returnedId(result);
    }

    private MvcTestResult post(String body) {
        return mvc.post().uri("/subscriptions").contentType(MediaType.APPLICATION_JSON).content(body).exchange();
    }

    private static UUID returnedId(MvcTestResult result) throws UnsupportedEncodingException {
        return UUID.fromString(JsonPath.read(result.getResponse().getContentAsString(), "$.id"));
    }

    private List<Map<String, Object>> storedSubscriptions() {
        return jdbc.sql("SELECT id, url FROM subscriptions").query().listOfRows();
    }

    private List<Map<String, Object>> storedEventTypes() {
        return jdbc.sql("SELECT subscription_id, event_type FROM subscription_event_types").query().listOfRows();
    }
}
