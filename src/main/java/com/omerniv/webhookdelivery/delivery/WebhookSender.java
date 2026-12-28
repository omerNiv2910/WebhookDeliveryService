package com.omerniv.webhookdelivery.delivery;

import com.omerniv.webhookdelivery.config.DeliveryProperties;
import com.omerniv.webhookdelivery.entities.ClaimedDelivery;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.stereotype.Component;

/** Makes one attempt to deliver an event. */
@Component
class WebhookSender {

    static {
        // Closes idle connections after 1 s, or up to 3 s later: Java checks only now and then. Many receivers close
        // them after 5 s, and reusing one at that moment would fail the attempt.
        // Set before the client below is created, because later changes have no effect.
        System.setProperty("jdk.httpclient.keepalive.timeout", "1");
    }

    // HTTP/1.1, because the default also asks plain-http receivers to switch to HTTP/2.
    // Redirects are not followed (also Java's default), because RetryPolicy treats a 3xx as a permanent failure.
    private final HttpClient httpClient = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    private final long timeoutMs;

    WebhookSender(DeliveryProperties delivery) {
        this.timeoutMs = delivery.timeoutMs();
    }

    /** A timeout or connection error is returned as a result, not thrown. */
    AttemptResult send(ClaimedDelivery delivery) {
        byte[] payload = delivery.payload().getBytes(StandardCharsets.UTF_8);
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(delivery.url()))
                .header("Content-Type", "application/json")
                .header("X-Event-Id", delivery.eventId())
                .POST(BodyPublishers.ofByteArray(payload));
        if (delivery.secret() != null) {
            request.header("X-Webhook-Signature", PayloadSigner.sign(delivery.secret(), delivery.eventId(), payload));
        }
        CompletableFuture<HttpResponse<Void>> responseFuture =
                httpClient.sendAsync(request.build(), BodyHandlers.discarding());
        try {
            // HttpRequest.timeout() would not cover a slow DNS lookup or a response body that never ends.
            HttpResponse<Void> response = responseFuture.get(timeoutMs, TimeUnit.MILLISECONDS);
            return AttemptResult.response(
                    response.statusCode(), response.headers().firstValue("Retry-After").orElse(null));
        } catch (TimeoutException e) {
            responseFuture.cancel(true); // closes the connection
            return AttemptResult.noResponse("timeout after " + timeoutMs + " ms");
        } catch (ExecutionException e) {
            // The class name, because the message is often null and the API returns this text as last_error.
            return AttemptResult.noResponse("connection error: " + e.getCause().getClass().getSimpleName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while sending event " + delivery.eventId(), e);
        }
    }
}
