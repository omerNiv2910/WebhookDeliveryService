package com.omerniv.webhookdelivery.service;

import com.omerniv.webhookdelivery.dao.SubscriberDao;
import com.omerniv.webhookdelivery.entities.Subscriber;
import com.omerniv.webhookdelivery.exceptions.InvalidRequestException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SubscriberService {

    private static final int MAX_PORT = 65535;
    private static final int MIN_SECRET_LENGTH = 16;
    private static final int MAX_SECRET_LENGTH = 255;

    private final SubscriberDao subscriberDao;

    public SubscriberService(SubscriberDao subscriberDao) {
        this.subscriberDao = subscriberDao;
    }

    /** Returns the new subscription id. */
    @Transactional
    public UUID register(Subscriber subscriber) {
        validate(subscriber);
        subscriberDao.save(subscriber);
        return subscriber.getId();
    }

    private static void validate(Subscriber subscriber) {
        String url = subscriber.getUrl();
        if (url == null || url.isBlank()) {
            throw new InvalidRequestException("url is required");
        }
        // The message leaves the URL out because it may hold credentials.
        if (!isUsableHttpUrl(url)) {
            throw new InvalidRequestException("url must be an http or https URL with a valid host and port");
        }
        Set<String> eventTypes = subscriber.getEventTypes();
        if (eventTypes.isEmpty()) {
            throw new InvalidRequestException("event_types must contain at least one event type");
        }
        if (eventTypes.stream().anyMatch(eventType -> eventType == null || eventType.isBlank())) {
            throw new InvalidRequestException("event_types must not contain null or blank values");
        }
        String secret = subscriber.getSecret();
        // The message leaves the secret out.
        if (secret != null && !isUsableSecret(secret)) {
            throw new InvalidRequestException("secret must be " + MIN_SECRET_LENGTH + " to " + MAX_SECRET_LENGTH
                    + " visible ASCII characters without spaces");
        }
    }

    /** Java's HTTP client refuses any other URL, so its deliveries could never be sent. */
    private static boolean isUsableHttpUrl(String url) {
        try {
            URI uri = new URI(url);
            boolean isHttp = "http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme());
            // getPort() is -1 when the URL has no port, which is fine.
            return isHttp && uri.getHost() != null && uri.getPort() <= MAX_PORT;
        } catch (URISyntaxException e) {
            return false;
        }
    }

    private static boolean isUsableSecret(String secret) {
        return secret.length() >= MIN_SECRET_LENGTH
                && secret.length() <= MAX_SECRET_LENGTH
                && secret.matches("\\p{Graph}+");
    }
}
