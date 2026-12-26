package com.omerniv.webhookdelivery.kafka;

import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.support.ProducerListener;

@Configuration
public class KafkaConfig {

    public static final String EVENTS_TOPIC = "events";

    private static final Logger log = LoggerFactory.getLogger(KafkaConfig.class);

    private static final int PARTITIONS = 6;

    /** Spring creates the topic at startup if it does not exist. */
    @Bean
    NewTopic eventsTopic() {
        return TopicBuilder.name(EVENTS_TOPIC)
                .partitions(PARTITIONS)
                .replicas(1) // there is only one broker
                .build();
    }

    /** Replaces Spring's default, which would also log the start of the payload. */
    @Bean
    ProducerListener<Object, Object> failedWriteLogger() {
        return new ProducerListener<>() {
            @Override
            public void onError(ProducerRecord<Object, Object> message, RecordMetadata metadata, Exception exception) {
                log.error("event {} was not confirmed by Kafka", message.key(), exception);
            }
        };
    }
}
