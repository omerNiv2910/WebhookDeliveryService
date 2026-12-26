package com.omerniv.webhookdelivery.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
@ActiveProfiles("test")
class HealthEndpointTests {

    private final MockMvcTester mvc;

    @Autowired
    HealthEndpointTests(WebApplicationContext context) {
        this.mvc = MockMvcTester.from(context);
    }

    @Test
    void healthIsOkOnceTheServiceHasStarted() {
        assertThat(mvc.get().uri("/health")).hasStatus(HttpStatus.OK);
    }
}
