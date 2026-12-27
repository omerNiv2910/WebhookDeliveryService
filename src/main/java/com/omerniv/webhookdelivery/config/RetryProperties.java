package com.omerniv.webhookdelivery.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** The assignment's retry settings. {@code maxAttempts} includes the first attempt. */
@ConfigurationProperties("retry")
public record RetryProperties(long baseDelayMs, int maxAttempts) {
}
