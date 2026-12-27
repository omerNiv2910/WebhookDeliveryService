package com.omerniv.webhookdelivery.delivery;

import static org.assertj.core.api.Assertions.assertThat;

import com.omerniv.webhookdelivery.config.RetryProperties;
import com.omerniv.webhookdelivery.entities.DeliveryOutcome;
import com.omerniv.webhookdelivery.entities.DeliveryStatus;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RetryPolicyTests {

    /** The base delay is 100 ms. Status 0 means no response. */
    @ParameterizedTest
    @CsvSource(textBlock = """
            # statusCode, retryAfter, attempt, maxAttempts, expectedStatus, expectedDelayMs
            200,            , 1,   5,   DELIVERED, 0
            299,            , 5,   5,   DELIVERED, 0
            500,            , 1,   5,   PENDING,   100
            503,            , 2,   5,   PENDING,   200
            599,            , 3,   5,   PENDING,   400
            0,              , 4,   5,   PENDING,   800
            0,              , 5,   5,   FAILED,    0
            500,            , 1,   1,   FAILED,    0
            503,           7, 1,   5,   PENDING,   100
            429,           7, 1,   5,   PENDING,   7000
            429,           0, 1,   5,   PENDING,   0
            429,   999999999, 1,   5,   PENDING,   999999999000
            429,            , 2,   5,   PENDING,   200
            429,          -1, 2,   5,   PENDING,   200
            429,         1.5, 2,   5,   PENDING,   200
            429,  9999999999, 2,   5,   PENDING,   200
            429, 'Wed, 21 Oct 2026 07:28:00 GMT', 2, 5, PENDING, 200
            429,           7, 5,   5,   FAILED,    0
            500,            , 100, 101, PENDING,   107374182400
            301,            , 1,   5,   FAILED,    0
            400,            , 1,   5,   FAILED,    0
            408,            , 1,   5,   FAILED,    0
            499,            , 1,   5,   FAILED,    0
            """)
    void resultDecidesStatusAndNextDelay(
            int statusCode, String retryAfter, int attempt, int maxAttempts,
            DeliveryStatus expectedStatus, long expectedDelayMs) {
        RetryPolicy policy = new RetryPolicy(new RetryProperties(100, maxAttempts));

        DeliveryOutcome outcome = policy.decideOutcome(
                new AttemptResult(statusCode, retryAfter, "what went wrong"), attempt);

        String expectedError = expectedStatus == DeliveryStatus.DELIVERED ? null : "what went wrong";
        assertThat(outcome).isEqualTo(new DeliveryOutcome(expectedStatus, expectedError, expectedDelayMs));
    }
}
