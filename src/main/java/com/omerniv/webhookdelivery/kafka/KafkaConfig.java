package com.omerniv.webhookdelivery.kafka;

import com.omerniv.webhookdelivery.config.RetryProperties;
import com.omerniv.webhookdelivery.exceptions.InvalidRequestException;
import com.omerniv.webhookdelivery.exceptions.UnreadableEventException;
import com.omerniv.webhookdelivery.service.EventsService;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.config.TopicConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ProducerListener;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.util.backoff.BackOff;
import org.springframework.util.backoff.ExponentialBackOff;

@Configuration
class KafkaConfig {

    /** The name Spring's recoverer uses for messages from the events topic. */
    private static final String DEAD_LETTER_TOPIC = EventsService.EVENTS_TOPIC + "-dlt";

    private static final Logger log = LoggerFactory.getLogger(KafkaConfig.class);

    private static final int PARTITIONS = 6;

    /** Spring creates the topic at startup if it does not exist. */
    @Bean
    NewTopic eventsTopic() {
        return TopicBuilder.name(EventsService.EVENTS_TOPIC)
                .partitions(PARTITIONS)
                .replicas(1) // there is only one broker
                .build();
    }

    /** Events that could not be saved. */
    @Bean
    NewTopic deadLetterTopic() {
        return TopicBuilder.name(DEAD_LETTER_TOPIC)
                .partitions(PARTITIONS) // a message keeps its partition number
                .replicas(1)
                .config(TopicConfig.RETENTION_MS_CONFIG, "-1") // kept until someone replays them
                .build();
    }

    /** Spring Boot applies this to every listener: retry with backoff, then move the event to the dead-letter topic. */
    @Bean
    DefaultErrorHandler errorHandler(KafkaTemplate<String, String> kafkaTemplate, RetryProperties retry) {
        var handler = new DefaultErrorHandler(deadLetterRecoverer(kafkaTemplate), retryBackOff(retry));
        // Otherwise a different error would restart the count and exceed the maximum.
        handler.setResetStateOnExceptionChange(false);
        // Trying again cannot fix the message itself.
        handler.addNotRetryableExceptions(UnreadableEventException.class, InvalidRequestException.class);
        // Spring does not log retries at the default level.
        handler.setRetryListeners((message, exception, attempt) ->
                log.warn("event {} was not saved, attempt {} of {}: {}",
                        message.key(), attempt, retry.maxAttempts(), rootCause(exception)));
        return handler;
    }

    /** Waits the base delay, then twice as long each time. Spring limits a single wait to 30 s. */
    static BackOff retryBackOff(RetryProperties retry) {
        var backOff = new ExponentialBackOff(retry.baseDelayMs(), 2);
        backOff.setMaxAttempts(retry.maxAttempts() - 1); // Spring counts only the retries
        return backOff;
    }

    /** Moves an event that cannot be saved to the dead-letter topic, unless the database connection is the problem. */
    private static ConsumerRecordRecoverer deadLetterRecoverer(KafkaTemplate<String, String> kafkaTemplate) {
        var deadLetters = new DeadLetterPublishingRecoverer(kafkaTemplate);
        return (message, exception) -> {
            if (isDatabaseConnectionFailure(exception)) {
                // Throwing makes Spring keep the event in Kafka and start a new round of attempts.
                throw new IllegalStateException(
                        "event " + message.key() + " stays in Kafka: the database connection failed", exception);
            }
            log.error("event {} cannot be saved, moving it to {}: {}",
                    message.key(), DEAD_LETTER_TOPIC, rootCause(exception));
            deadLetters.accept(message, exception);
        };
    }

    /** True if the event is not at fault: no connection could be opened, or it broke while saving. */
    private static boolean isDatabaseConnectionFailure(Throwable exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof CannotCreateTransactionException
                    // Hibernate throws this when the connection breaks during the transaction.
                    || cause instanceof org.hibernate.TransactionException) {
                return true;
            }
        }
        return false;
    }

    /** As text, because a logger would print the stack trace of an exception. */
    private static String rootCause(Exception exception) {
        return NestedExceptionUtils.getMostSpecificCause(exception).toString();
    }

    /** Replaces Spring's default, which would also log the start of the payload. */
    @Bean
    ProducerListener<Object, Object> failedWriteLogger() {
        return new ProducerListener<>() {
            @Override
            public void onError(ProducerRecord<Object, Object> message, RecordMetadata metadata, Exception exception) {
                log.error("event {} was not confirmed by Kafka (topic {})", message.key(), message.topic(), exception);
            }
        };
    }
}
