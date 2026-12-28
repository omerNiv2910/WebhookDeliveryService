package com.omerniv.webhookdelivery.delivery;

import static org.assertj.core.api.Assertions.assertThat;

import com.omerniv.webhookdelivery.config.DeliveryProperties;
import com.omerniv.webhookdelivery.entities.ClaimedDelivery;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The sender against a server that answers with exactly the bytes a test gives it. */
@Timeout(20) // without a working delivery timeout, a stalled response would hang the build
class WebhookSenderTests {

    private static final long TIMEOUT_MS = 500;
    private static final String PAYLOAD = "{\"b\":1.00,\"a\":\"\\u0000é\"}";

    private final WebhookSender sender = new WebhookSender(new DeliveryProperties(TIMEOUT_MS));
    private final CompletableFuture<String> receivedRequest = new CompletableFuture<>();
    private final CompletableFuture<Void> connectionClosed = new CompletableFuture<>();
    private ServerSocket server;

    @BeforeEach
    void startServer() throws IOException {
        server = new ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"));
    }

    @AfterEach
    void stopServer() throws IOException {
        server.close();
    }

    @Test
    void payloadIsSentUnchangedWithTheRequiredHeaders() throws Exception {
        answerOnce("HTTP/1.1 429 Too Many Requests\r\nRetry-After: 7\r\nContent-Length: 0\r\n\r\n");

        assertThat(send()).isEqualTo(new AttemptResult(429, "7", "HTTP 429"));

        assertThat(receivedRequest.get(3, TimeUnit.SECONDS))
                .startsWith("POST /hook?x=1 HTTP/1.1\r\n")
                .contains("\r\nContent-Type: application/json\r\n")
                .contains("\r\nX-Event-Id: evt_1\r\n")
                .endsWith("\r\n\r\n" + PAYLOAD);
    }

    /** The signature was computed with OpenSSL, so that a wrong formula cannot confirm itself. */
    @Test
    void deliveryWithASecretIsSignedAndOtherwiseUnchanged() throws Exception {
        answerOnce("HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n");

        assertThat(send("test-secret-0123456789")).isEqualTo(new AttemptResult(200, null, "HTTP 200"));

        assertThat(receivedRequest.get(3, TimeUnit.SECONDS))
                .startsWith("POST /hook?x=1 HTTP/1.1\r\n")
                .contains("\r\nContent-Type: application/json\r\n")
                .contains("\r\nX-Event-Id: evt_1\r\n")
                .containsOnlyOnce("\r\nX-Webhook-Signature: "
                        + "sha256=9d242447216131eaae7be810b7f125611c65e61250e2a95db9f6078ec80469ce\r\n")
                .endsWith("\r\n\r\n" + PAYLOAD);
    }

    @Test
    void deliveryWithoutASecretHasNoSignatureHeader() throws Exception {
        answerOnce("HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n");

        assertThat(send(null)).isEqualTo(new AttemptResult(200, null, "HTTP 200"));

        assertThat(receivedRequest.get(3, TimeUnit.SECONDS)).doesNotContainIgnoringCase("X-Webhook-Signature");
    }

    /** Java's default would keep the idle connection open for 30 s. */
    @Test
    void idleConnectionIsClosed() throws Exception {
        answerOnce("HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n");

        assertThat(send()).isEqualTo(new AttemptResult(200, null, "HTTP 200"));

        connectionClosed.get(10, TimeUnit.SECONDS);
    }

    /** Nothing arrives, or the body never finishes. */
    @ParameterizedTest
    @ValueSource(strings = {"", "HTTP/1.1 200 OK\r\nContent-Length: 10\r\n\r\n"})
    void stalledResponseTimesOut(String partOfResponse) throws Exception {
        answerOnce(partOfResponse);

        long start = System.nanoTime();
        AttemptResult result = send();
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(result).isEqualTo(AttemptResult.noResponse("timeout after 500 ms"));
        assertThat(elapsed).isBetween(Duration.ofMillis(TIMEOUT_MS), Duration.ofSeconds(3));
        connectionClosed.get(3, TimeUnit.SECONDS);
    }

    @Test
    void refusedConnectionIsReportedAsAConnectionError() throws IOException {
        server.close();

        assertThat(send()).isEqualTo(AttemptResult.noResponse("connection error: ConnectException"));
    }

    private AttemptResult send() {
        return send(null);
    }

    private AttemptResult send(String secret) {
        String url = "http://127.0.0.1:" + server.getLocalPort() + "/hook?x=1";
        return sender.send(new ClaimedDelivery("evt_1", UUID.randomUUID(), url, 0, PAYLOAD, secret));
    }

    /** Answers one request, then waits for the client to close the connection. */
    private void answerOnce(String response) {
        Thread.ofVirtual().start(() -> {
            try (Socket connection = server.accept()) {
                receivedRequest.complete(readRequest(connection));
                connection.getOutputStream().write(response.getBytes(StandardCharsets.UTF_8));
                if (connection.getInputStream().read() == -1) {
                    connectionClosed.complete(null);
                }
            } catch (IOException e) {
                connectionClosed.complete(null); // a reset also means closed
            }
        });
    }

    /** Reads until the payload's last character, because the client keeps the connection open. */
    private static String readRequest(Socket connection) throws IOException {
        StringBuilder request = new StringBuilder();
        byte[] buffer = new byte[4096];
        while (!request.toString().endsWith("}")) {
            int length = connection.getInputStream().read(buffer);
            request.append(new String(buffer, 0, length, StandardCharsets.UTF_8));
        }
        return request.toString();
    }
}
