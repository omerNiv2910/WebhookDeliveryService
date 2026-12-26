package com.omerniv.webhookdelivery.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.omerniv.webhookdelivery.KafkaIntegrationTest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.context.WebApplicationContext;

/** Each test uses its own event ids, because messages stay in the topic. */
@KafkaIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class EventSubmissionKafkaTests {

    private static final int MAX_EVENT_BYTES = 1_000_000;

    private final MockMvcTester mvc;
    private final EmbeddedKafkaBroker broker;
    private final KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    EventSubmissionKafkaTests(
            WebApplicationContext context, EmbeddedKafkaBroker broker, KafkaTemplate<String, String> kafkaTemplate) {
        this.mvc = MockMvcTester.from(context);
        this.broker = broker;
        this.kafkaTemplate = kafkaTemplate;
    }

    @Test
    void acceptedEventReturnsItsIdAndIsWrittenToKafka() {
        // As doubles, 1.00 would become 1.0 and the longer number would be rounded.
        MvcTestResult result = post("""
                {
                  "id": "evt_123",
                  "type": "order.created",
                  "payload": { "amount": 1.00, "exact": 1234567890.12345678901234567890, "name": "\u00e9\u05d0" }
                }
                """);

        assertThat(result).hasStatus(HttpStatus.ACCEPTED);
        assertThat(result).bodyJson().isStrictlyEqualTo("""
                { "id": "evt_123" }
                """);
        assertThat(messagesWithKey("evt_123")).containsExactly("""
                {"id":"evt_123","type":"order.created",\
                "payload":{"amount":1.00,"exact":1234567890.12345678901234567890,"name":"\u00e9\u05d0"}}""");
    }

    @Test
    void eventOfOneMegabyteIsAcceptedAndOneByteMoreIsRejected() {
        // The longest id, because the key also counts towards Kafka's own limit.
        String largestId = "a".repeat(255);
        String tooLargeId = "b".repeat(255);
        String largest = eventOfSize(MAX_EVENT_BYTES, largestId);

        assertThat(post(largest)).hasStatus(HttpStatus.ACCEPTED);
        assertThat(post(eventOfSize(MAX_EVENT_BYTES + 1, tooLargeId))).hasStatus(HttpStatus.BAD_REQUEST);

        assertThat(messagesWithKey(largestId)).containsExactly(largest);
        assertThat(messagesWithKey(tooLargeId)).isEmpty();
    }

    @Test
    void failedWriteIsLoggedWithTheEventIdButNotThePayload(CapturedOutput output) {
        // Sent directly, because POST refuses an event this large. Kafka's client then fails without waiting.
        String tooLargeForKafka = "private payload" + "x".repeat(2 * MAX_EVENT_BYTES);

        assertThatExceptionOfType(KafkaException.class)
                .isThrownBy(() -> kafkaTemplate.send("events", "evt_failed", tooLargeForKafka));

        assertThat(output).contains("event evt_failed was not confirmed by Kafka");
        assertThat(output).doesNotContain("private payload");
    }

    /** Formatted like the message in Kafka, so that both have the same size. */
    private static String eventOfSize(int bytes, String id) {
        // One two-byte character, so that counting characters instead of bytes would fail the test.
        String event = """
                {"id":"%s","type":"order.created","payload":"\u00e9%s"}""";
        int bytesWithoutFiller = event.formatted(id, "").getBytes(StandardCharsets.UTF_8).length;
        return event.formatted(id, "x".repeat(bytes - bytesWithoutFiller));
    }

    private MvcTestResult post(String body) {
        return mvc.post().uri("/events").contentType(MediaType.APPLICATION_JSON).content(body).exchange();
    }

    /** Reads the topic up to its current end. That is enough, because POST answers only after the write. */
    private List<String> messagesWithKey(String key) {
        Map<String, Object> properties = KafkaTestUtils.consumerProps(broker, "event-submission-tests", false);
        var factory = new DefaultKafkaConsumerFactory<>(properties, new StringDeserializer(), new StringDeserializer());
        try (Consumer<String, String> consumer = factory.createConsumer()) {
            List<TopicPartition> partitions = consumer.partitionsFor("events").stream()
                    .map(partition -> new TopicPartition(partition.topic(), partition.partition()))
                    .toList();
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            Map<TopicPartition, Long> ends = consumer.endOffsets(partitions);

            List<String> messages = new ArrayList<>();
            while (ends.entrySet().stream().anyMatch(end -> consumer.position(end.getKey()) < end.getValue())) {
                for (ConsumerRecord<String, String> message : consumer.poll(Duration.ofMillis(100))) {
                    if (key.equals(message.key())) {
                        messages.add(message.value());
                    }
                }
            }
            return messages;
        }
    }
}
