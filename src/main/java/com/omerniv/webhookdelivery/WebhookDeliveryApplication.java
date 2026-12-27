package com.omerniv.webhookdelivery;

import java.security.Security;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class WebhookDeliveryApplication {

    public static void main(String[] args) {
        // Java remembers a failed DNS lookup for 10 s, so retries could miss that a subscriber is back.
        // Set here because Java reads it only once, at the first lookup.
        Security.setProperty("networkaddress.cache.negative.ttl", "0");
        SpringApplication.run(WebhookDeliveryApplication.class, args);
    }
}
