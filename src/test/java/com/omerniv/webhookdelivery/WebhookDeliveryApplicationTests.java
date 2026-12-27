package com.omerniv.webhookdelivery;

import static org.assertj.core.api.Assertions.assertThat;

import com.omerniv.webhookdelivery.config.DeliveryProperties;
import com.omerniv.webhookdelivery.config.RetryProperties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class WebhookDeliveryApplicationTests {

    @Test
    void contextLoads() {
    }

    @Test
    void settingsHaveTheDocumentedDefaults(@Autowired RetryProperties retry, @Autowired DeliveryProperties delivery) {
        assertThat(retry).isEqualTo(new RetryProperties(1000, 5));
        assertThat(delivery).isEqualTo(new DeliveryProperties(5000));
    }

    /** Loads only application.yml and this setting, not the whole application again. */
    @Test
    void timeoutIsReadFromTheDocumentedVariable() {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(DeliverySettings.class)
                .withPropertyValues("DELIVERY_TIMEOUT_MS=1234")
                .run(context -> assertThat(context.getBean(DeliveryProperties.class))
                        .isEqualTo(new DeliveryProperties(1234)));
    }

    @EnableConfigurationProperties(DeliveryProperties.class)
    static class DeliverySettings {
    }
}
