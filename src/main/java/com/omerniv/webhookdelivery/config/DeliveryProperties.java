package com.omerniv.webhookdelivery.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code timeoutMs} covers one whole attempt: connecting, sending and reading the response. */
@ConfigurationProperties("delivery")
public record DeliveryProperties(long timeoutMs) {
}
