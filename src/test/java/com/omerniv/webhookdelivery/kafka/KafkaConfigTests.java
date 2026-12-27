package com.omerniv.webhookdelivery.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.omerniv.webhookdelivery.config.RetryProperties;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.NestedRuntimeException;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.ListenerExecutionFailedException;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.orm.jpa.JpaSystemException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.util.backoff.BackOffExecution;

/** Calls the real error handler the way Spring's listener container does, without Kafka or a database. */
class KafkaConfigTests {

    private static final ConsumerRecord<String, String> MESSAGE =
            new ConsumerRecord<>("events", 0, 0, "evt_123", "{}");

    private final KafkaTemplate<String, String> kafkaTemplate = mock();
    private final Consumer<String, String> consumer = mock();
    private final MessageListenerContainer container = mock();

    @BeforeEach
    void containerIsRunningAndKafkaConfirmsEveryWrite() {
        when(container.isRunning()).thenReturn(true); // otherwise Spring skips the waits
        when(kafkaTemplate.send(any(ProducerRecord.class))).thenReturn(CompletableFuture.completedFuture(null));
    }

    @ParameterizedTest
    @MethodSource
    void retryDelaysDoubleAndStopAfterMaxAttempts(RetryProperties retry, List<Long> expectedDelays) {
        BackOffExecution execution = KafkaConfig.retryBackOff(retry).start();

        List<Long> delays = Stream.generate(execution::nextBackOff)
                .takeWhile(delay -> delay != BackOffExecution.STOP)
                .limit(20)
                .toList();

        assertThat(delays).isEqualTo(expectedDelays);
    }

    static Stream<Arguments> retryDelaysDoubleAndStopAfterMaxAttempts() {
        return Stream.of(
                Arguments.of(new RetryProperties(1000, 5), List.of(1000L, 2000L, 4000L, 8000L)),
                Arguments.of(new RetryProperties(1000, 1), List.of()),
                Arguments.of(new RetryProperties(1000, 8),
                        List.of(1000L, 2000L, 4000L, 8000L, 16000L, 30000L, 30000L)));
    }

    @Test
    void errorHandlerWaitsBetweenAttempts() {
        DefaultErrorHandler handler = errorHandler(100, 3);
        List<Long> waits = new ArrayList<>();

        for (int failure = 1; failure <= 2; failure++) {
            long start = System.nanoTime();
            assertThat(isMovedAfter(handler, new CannotAcquireLockException("locked"))).isFalse();
            waits.add(Duration.ofNanos(System.nanoTime() - start).toMillis());
        }

        // Only minimums, because a slow machine can wait longer. 5 ms less, because Spring uses a coarser clock.
        assertThat(waits.get(0)).isGreaterThanOrEqualTo(95);
        assertThat(waits.get(1)).isGreaterThanOrEqualTo(195);
        assertThat(isMovedAfter(handler, new CannotAcquireLockException("locked"))).isTrue();
        verify(kafkaTemplate).send(any(ProducerRecord.class));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void eventStaysInKafkaWhileTheDatabaseConnectionFails(int maxAttempts) {
        DefaultErrorHandler handler = errorHandler(1, maxAttempts);
        var notOpened = new CannotCreateTransactionException("no connection");
        var brokenWhileSaving = new JpaSystemException(
                new RuntimeException(new org.hibernate.TransactionException("connection broke")));

        // Three full rounds. In the second one the other error comes last.
        for (int failure = 1; failure <= 3 * maxAttempts; failure++) {
            assertThat(isMovedAfter(handler, failure % 2 == 0 ? notOpened : brokenWhileSaving)).isFalse();
        }

        verify(kafkaTemplate, never()).send(any(ProducerRecord.class));
    }

    private DefaultErrorHandler errorHandler(long baseDelayMs, int maxAttempts) {
        return new KafkaConfig().errorHandler(kafkaTemplate, new RetryProperties(baseDelayMs, maxAttempts));
    }

    /** Reports one failed attempt. The handler throws if Kafka should offer the message again. */
    private boolean isMovedAfter(DefaultErrorHandler handler, RuntimeException failure) {
        try {
            handler.handleRemaining(
                    new ListenerExecutionFailedException("failed", failure), List.of(MESSAGE), consumer, container);
            return true;
        } catch (NestedRuntimeException e) {
            return false;
        }
    }
}
