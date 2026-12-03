package com.integration;

import com.security.CaptchaVerifier;
import com.security.GoogleTokenVerifier;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.ObjectMapper;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

// Base for all @SpringBootTest integration tests: boots the real app against a real,
// throwaway Postgres container (Docker required) instead of mocks, so these exercise the
// real Spring Security filter chain, real Flyway migrations, and real DB persistence -
// exactly what the pure unit tests in AuthServiceTest etc. structurally cannot verify.
// MockMvc drives requests through the real DispatcherServlet without binding an OS port.
//
// The container is started once in a static initializer (not Testcontainers' per-class
// @Container lifecycle) and shared across every subclass, so the JVM only pays the
// container-startup cost once for the whole test run.
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
public abstract class IntegrationTestBase {

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    // same image as docker compose, so tests run against the broker version we ship with
    static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:4-management");

    static {
        POSTGRES.start();
        RABBIT.start();
    }

    // .env loading only happens in ILoveShopping2Application.main(), which @SpringBootTest
    // never calls - so every ${...} placeholder application.properties relies on is supplied
    // here directly instead, bypassing the env-var indirection entirely.
    @DynamicPropertySource
    static void overrideProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("jwt.secret", () -> "integration-test-only-secret-key-that-is-long-enough-for-hs256");
        registry.add("jwt.expiration", () -> "1800000");
        registry.add("refresh.expiration", () -> "432000000");
        registry.add("reset.expiration", () -> "1800000");
        registry.add("app.frontend.url", () -> "http://localhost:3000");
        registry.add("cloudinary.cloud-name", () -> "test");
        registry.add("cloudinary.api-key", () -> "test");
        registry.add("cloudinary.api-secret", () -> "test");
        registry.add("recaptcha.secret", () -> "test");
        registry.add("google.client-id", () -> "test-client-id");
        registry.add("totp.encryption-key", () -> "integration-test-only-totp-encryption-key");
        // 32 bytes, base64 ("integration-test-only-data-key!!"); fixed so test runs are reproducible
        registry.add("app.data-encryption-key", () -> "aW50ZWdyYXRpb24tdGVzdC1vbmx5LWRhdGEta2V5ISE=");
        registry.add("spring.rabbitmq.host", RABBIT::getHost);
        registry.add("spring.rabbitmq.port", RABBIT::getAmqpPort);
        registry.add("spring.rabbitmq.username", RABBIT::getAdminUsername);
        registry.add("spring.rabbitmq.password", RABBIT::getAdminPassword);
        // fake values: no test talks to real Stripe (the gateway is mocked or WireMock-stubbed)
        registry.add("stripe.secret-key", () -> "sk_test_integration_dummy");
        registry.add("stripe.webhook-secret", () -> "whsec_integration_test_secret");
    }

    @Autowired
    protected MockMvc mockMvc;
    @Autowired
    protected ObjectMapper objectMapper;

    // replaces the real GoogleRecaptchaVerifier so integration tests never call Google
    @MockitoBean
    protected CaptchaVerifier captchaVerifier;

    // replaces the real GoogleIdTokenVerifierImpl so integration tests never call Google;
    // individual tests stub verify(...) with whatever Optional they need
    @MockitoBean
    protected GoogleTokenVerifier googleTokenVerifier;

    @BeforeEach
    void allowCaptchaByDefault() {
        when(captchaVerifier.verify(any())).thenReturn(true);
    }
}
