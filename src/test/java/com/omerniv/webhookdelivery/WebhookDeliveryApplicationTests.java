package com.omerniv.webhookdelivery;

import static org.assertj.core.api.Assertions.assertThat;

import com.omerniv.webhookdelivery.config.RetryProperties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class WebhookDeliveryApplicationTests {

    @Test
    void contextLoads() {
    }

    @Test
    void retrySettingsHaveTheDocumentedDefaults(@Autowired RetryProperties retry) {
        assertThat(retry).isEqualTo(new RetryProperties(1000, 5));
    }
}
