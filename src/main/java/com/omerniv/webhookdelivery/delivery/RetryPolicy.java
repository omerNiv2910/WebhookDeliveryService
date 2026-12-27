package com.omerniv.webhookdelivery.delivery;

import com.omerniv.webhookdelivery.config.RetryProperties;
import com.omerniv.webhookdelivery.entities.DeliveryOutcome;
import com.omerniv.webhookdelivery.entities.DeliveryStatus;
import org.springframework.stereotype.Component;

/** The assignment's delivery rules: what the result of an attempt means for the delivery. */
@Component
class RetryPolicy {

    private static final int TOO_MANY_REQUESTS = 429;

    /** Keeps the doubled delay from overflowing when MAX_ATTEMPTS is very high. */
    private static final int MAX_DOUBLINGS = 30;

    private final RetryProperties retry;

    RetryPolicy(RetryProperties retry) {
        this.retry = retry;
    }

    /** {@code attempt} is 1 for the first attempt. */
    DeliveryOutcome decideOutcome(AttemptResult result, int attempt) {
        int statusCode = result.statusCode();
        if (statusCode >= 200 && statusCode < 300) {
            return new DeliveryOutcome(DeliveryStatus.DELIVERED, null, 0);
        }
        boolean retryable = statusCode == AttemptResult.NO_RESPONSE
                || statusCode == TOO_MANY_REQUESTS
                || statusCode >= 500;
        if (!retryable || attempt >= retry.maxAttempts()) {
            return new DeliveryOutcome(DeliveryStatus.FAILED, result.description(), 0);
        }
        return new DeliveryOutcome(DeliveryStatus.PENDING, result.description(), retryDelayMs(result, attempt));
    }

    private long retryDelayMs(AttemptResult result, int attempt) {
        String retryAfter = result.retryAfter();
        // Anything but a plain number of seconds, such as a date, gets the normal backoff. Nine digits cannot overflow.
        if (result.statusCode() == TOO_MANY_REQUESTS && retryAfter != null && retryAfter.matches("[0-9]{1,9}")) {
            return Long.parseLong(retryAfter) * 1000;
        }
        // Doubles after every attempt.
        return retry.baseDelayMs() << Math.min(attempt - 1, MAX_DOUBLINGS);
    }
}
