package com.omerniv.webhookdelivery.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.jayway.jsonpath.JsonPath;
import java.io.UnsupportedEncodingException;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.common.errors.TimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockReset;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.context.WebApplicationContext;

/** What POST /events accepts and refuses. Kafka is mocked here; {@link EventSubmissionKafkaTests} uses a real one. */
@SpringBootTest
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
class EventSubmissionEndpointTests {

    private final MockMvcTester mvc;

    // Reset before each test, because the error handler already calls the mock at startup.
    @MockitoBean(reset = MockReset.BEFORE)
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    EventSubmissionEndpointTests(WebApplicationContext context) {
        this.mvc = MockMvcTester.from(context);
    }

    @BeforeEach
    void kafkaConfirmsEveryWrite() {
        when(kafkaTemplate.send(anyString(), anyString(), anyString()))
                .thenReturn(CompletableFuture.completedFuture(null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"evt 123", "evt.json", "evt:123", "evt;123", "evt%123", "evt/123", "~!@#$^&*()_+-=[]{}<>?"})
    void idWithInnerSpacesOrPunctuationIsAcceptedAndReturnedUnchanged(String id) throws Exception {
        assertAcceptedAndPublished(id);
    }

    @Test
    void idOf255CharactersIsAccepted() throws Exception {
        assertAcceptedAndPublished("e".repeat(255));
    }

    @Test
    void idOf256CharactersIsRejectedAndNotPublished() {
        assertRejectedAndNotPublished(eventWithId("e".repeat(256)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "{}", "[1,\"a\"]", "\"text\"", "1.00", "false"})
    void anyJsonValueIsAcceptedAsPayload(String payload) {
        assertThat(post("""
                { "id": "evt_123", "type": "order.created", "payload": %s }
                """.formatted(payload))).hasStatus(HttpStatus.ACCEPTED);

        verify(kafkaTemplate).send("events", "evt_123", """
                {"id":"evt_123","type":"order.created","payload":%s}""".formatted(payload));
    }

    @Test
    void unknownFieldsAreIgnored() {
        assertThat(post("""
                { "id": "evt_123", "type": "order.created", "payload": {}, "unknown": true }
                """)).hasStatus(HttpStatus.ACCEPTED);

        verify(kafkaTemplate).send("events", "evt_123", """
                {"id":"evt_123","type":"order.created","payload":{}}""");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"2030-01-02T03:04:05Z\"", "\"junk\"", "{}"})
    void createdAtFromTheCallerIsIgnored(String createdAt) {
        assertThat(post("""
                { "id": "evt_123", "type": "order.created", "payload": {}, "createdAt": %s }
                """.formatted(createdAt))).hasStatus(HttpStatus.ACCEPTED);

        verify(kafkaTemplate).send("events", "evt_123", """
                {"id":"evt_123","type":"order.created","payload":{}}""");
    }

    // A double backslash leaves the escape for the JSON parser, so the control character arrives inside the value.
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            id missing             | { "type": "order.created", "payload": {} }
            id null                | { "id": null, "type": "order.created", "payload": {} }
            id empty               | { "id": "", "type": "order.created", "payload": {} }
            id blank               | { "id": " ", "type": "order.created", "payload": {} }
            id not ASCII           | { "id": "evt_\\u00e9", "type": "order.created", "payload": {} }
            id with leading space  | { "id": " evt_123", "type": "order.created", "payload": {} }
            id with trailing space | { "id": "evt_123 ", "type": "order.created", "payload": {} }
            id with newline        | { "id": "evt\\n123", "type": "order.created", "payload": {} }
            id ending in newline   | { "id": "evt_123\\n", "type": "order.created", "payload": {} }
            id with NUL            | { "id": "evt\\u0000123", "type": "order.created", "payload": {} }
            type missing           | { "id": "evt_123", "payload": {} }
            type null              | { "id": "evt_123", "type": null, "payload": {} }
            type empty             | { "id": "evt_123", "type": "", "payload": {} }
            type blank             | { "id": "evt_123", "type": " ", "payload": {} }
            type with NUL          | { "id": "evt_123", "type": "order\\u0000created", "payload": {} }
            payload missing        | { "id": "evt_123", "type": "order.created" }
            """)
    void invalidEventIsRejectedAndNotPublished(String description, String body) {
        assertRejectedAndNotPublished(body);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            empty body     | ''
            malformed JSON | { "id": "evt_123", "type": "order.created", "payload": {}
            JSON null      | null
            JSON array     | []
            id an object   | { "id": {}, "type": "order.created", "payload": {} }
            """)
    void unreadableBodyIsRejectedAndNotPublished(String description, String body) {
        assertRejectedAndNotPublished(body);
    }

    @Test
    void malformedJsonIsNotQuotedInTheLog(CapturedOutput output) {
        assertThat(post("{ \"id\": \"evt_123\", \"payload\": private-payload }"))
                .hasStatus(HttpStatus.BAD_REQUEST)
                .hasContentType(MediaType.APPLICATION_PROBLEM_JSON);

        assertThat(output).doesNotContain("private-payload");
    }

    @Test
    void eventIsNotAcceptedWhenKafkaCannotBeReached() {
        when(kafkaTemplate.send(anyString(), anyString(), anyString())).thenThrow(new KafkaException("Send failed"));

        assertNotAccepted();
    }

    @Test
    void eventIsNotAcceptedWhenKafkaDoesNotConfirmTheWrite() {
        when(kafkaTemplate.send(anyString(), anyString(), anyString()))
                .thenReturn(CompletableFuture.failedFuture(new TimeoutException("not confirmed")));

        assertNotAccepted();
    }

    private void assertAcceptedAndPublished(String id) throws UnsupportedEncodingException {
        MvcTestResult result = post(eventWithId(id));

        assertThat(result).hasStatus(HttpStatus.ACCEPTED);
        String returnedId = JsonPath.read(result.getResponse().getContentAsString(), "$.id");
        assertThat(returnedId).isEqualTo(id);
        verify(kafkaTemplate).send(eq("events"), eq(id), any());
    }

    private void assertRejectedAndNotPublished(String body) {
        assertThat(post(body)).hasStatus(HttpStatus.BAD_REQUEST);
        verifyNoInteractions(kafkaTemplate);
    }

    private void assertNotAccepted() {
        assertThat(post(eventWithId("evt_123")))
                .hasStatus(HttpStatus.SERVICE_UNAVAILABLE)
                .hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
    }

    private static String eventWithId(String id) {
        return """
                { "id": "%s", "type": "order.created", "payload": {} }
                """.formatted(id);
    }

    private MvcTestResult post(String body) {
        return mvc.post().uri("/events").contentType(MediaType.APPLICATION_JSON).content(body).exchange();
    }
}
