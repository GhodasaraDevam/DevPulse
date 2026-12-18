package com.devpulse.backend.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.devpulse.backend.auth.security.PostgresRateLimiterService;
import com.devpulse.backend.auth.security.RateLimitProperties;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest(properties = {
        "app.outbox.enabled=false",
        "app.websocket.bridge-enabled=false",
        "app.notification.consumer-enabled=false",
        "app.rate-limit.enabled=true",
        "app.rate-limit.auth-max-requests=3",
        "app.rate-limit.auth-window-seconds=60",
        "management.endpoints.web.exposure.include=health,prometheus",
        "management.prometheus.metrics.export.enabled=true"
})
@ActiveProfiles("dev")
class Phase17HardeningIntegrationTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private PostgresRateLimiterService rateLimiterService;

    @Autowired
    private RateLimitProperties rateLimitProperties;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private MeterRegistry meterRegistry;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();
        jdbcTemplate.execute("DELETE FROM rate_limit_buckets");
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.execute("DELETE FROM rate_limit_buckets");
    }

    @Test
    void productionConfigValidatorRejectsExamplePlaceholdersWithoutLeakingSecrets() {
        String sentinelSecret = "replace-with-a-random-secret-at-least-32-bytes-long";
        MockEnvironment env = new MockEnvironment()
                .withProperty("spring.datasource.url", "jdbc:postgresql://postgres:5432/devpulse")
                .withProperty("spring.datasource.username", "prod_user")
                .withProperty("spring.datasource.password", "replace_with_strong_pg_password")
                .withProperty("app.auth.jwt.secret", sentinelSecret)
                .withProperty("spring.rabbitmq.username", "prod_rmq")
                .withProperty("spring.rabbitmq.password", "prod_rmq_strong_pw")
                .withProperty("app.storage.endpoint", "http://minio:9000")
                .withProperty("app.storage.access-key", "prod_minio")
                .withProperty("app.storage.secret-key", "prod_minio_strong_pw")
                .withProperty("app.github.worker-enabled", "true")
                .withProperty("app.github.webhook-secret", "CHANGE-ME-webhook")
                .withProperty("app.auth.cors.allowed-origins", "https://devpulse.example.com");

        assertThatThrownBy(() -> ProductionConfigValidator.validateProperties(env))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SPRING_DATASOURCE_PASSWORD")
                .hasMessageContaining("JWT_SECRET")
                .hasMessageContaining("GITHUB_WEBHOOK_SECRET")
                .hasMessageNotContaining(sentinelSecret)
                .hasMessageNotContaining("replace_with_strong_pg_password");
    }

    @Test
    void productionConfigValidatorAcceptsValidProductionConfiguration() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("spring.datasource.url", "jdbc:postgresql://postgres:5432/devpulse")
                .withProperty("spring.datasource.username", "prod_user")
                .withProperty("spring.datasource.password", "StrongProdDbPass!2026")
                .withProperty("app.auth.jwt.secret", "K8xPq2mN9vL4rT7wZ1bC6fH3jY5nQ8sD")
                .withProperty("spring.rabbitmq.username", "prod_rmq")
                .withProperty("spring.rabbitmq.password", "StrongProdRmqPass!2026")
                .withProperty("app.storage.endpoint", "http://minio:9000")
                .withProperty("app.storage.access-key", "prod_minio_key")
                .withProperty("app.storage.secret-key", "StrongProdMinioPass!2026")
                .withProperty("app.github.worker-enabled", "true")
                .withProperty("app.github.webhook-secret", "StrongGitHubWebhookSecret!2026")
                .withProperty("app.auth.cors.allowed-origins", "https://devpulse.example.com");

        ProductionConfigValidator.validateProperties(env);
    }

    @Test
    void rateLimiterEnforcesWindowAcrossConcurrentReplicasAndCleansExpiredBuckets() throws Exception {
        String key = "auth:/api/v1/auth/login:" + UUID.randomUUID();
        PostgresRateLimiterService replicaA = new PostgresRateLimiterService(jdbcTemplate, rateLimitProperties);
        PostgresRateLimiterService replicaB = new PostgresRateLimiterService(jdbcTemplate, rateLimitProperties);

        Instant t0 = Instant.parse("2026-12-17T10:00:10Z");
        int threads = 6;
        CountDownLatch latch = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        List<Future<PostgresRateLimiterService.RateLimitDecision>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < threads; i++) {
                final PostgresRateLimiterService svc = (i % 2 == 0) ? replicaA : replicaB;
                futures.add(executor.submit(() -> {
                    latch.await(5, TimeUnit.SECONDS);
                    return svc.checkAndIncrement(key, 3, 60, t0);
                }));
            }
            latch.countDown();

            int allowedCount = 0;
            int blockedCount = 0;
            for (Future<PostgresRateLimiterService.RateLimitDecision> f : futures) {
                if (f.get(5, TimeUnit.SECONDS).allowed()) {
                    allowedCount++;
                } else {
                    blockedCount++;
                }
            }
            assertThat(allowedCount).isEqualTo(3);
            assertThat(blockedCount).isEqualTo(3);
        } finally {
            executor.shutdownNow();
        }

        // Next window resets cleanly
        Instant nextWindow = t0.plusSeconds(60);
        assertThat(replicaA.checkAndIncrement(key, 3, 60, nextWindow).allowed()).isTrue();

        // Expired bucket cleanup
        int purged = rateLimiterService.purgeExpiredBuckets(t0.plusSeconds(7200));
        assertThat(purged).isGreaterThanOrEqualTo(2);
    }

    @Test
    void rateLimitFilterReturns429WithRetryAfterHeader() throws Exception {
        for (int i = 0; i < 3; i++) {
            mockMvc.perform(post("/api/v1/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"nobody@devpulse.local\",\"password\":\"wrong\"}"))
                    .andExpect(header().exists("X-RateLimit-Limit"));
        }

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"nobody@devpulse.local\",\"password\":\"wrong\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(header().string("X-RateLimit-Remaining", "0"));
    }

    @Test
    void requestCorrelationFilterValidatesGeneratesAndEchoesRequestIdAndMetricsExpose() throws Exception {
        // 1. Missing X-Request-Id -> generates UUID
        MvcResult missingRes = mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(header().exists("X-Request-Id"))
                .andReturn();
        String generated = missingRes.getResponse().getHeader("X-Request-Id");
        assertThat(generated).matches("^[A-Za-z0-9._-]{1,64}$");

        // 2. Valid X-Request-Id -> echoed
        mockMvc.perform(get("/actuator/health").header("X-Request-Id", "req-valid_123.abc"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Request-Id", "req-valid_123.abc"));

        // 3. Invalid characters and oversized (>64) X-Request-Id -> replaced safely
        assertThat(RequestCorrelationFilter.resolveRequestId("bad id\r\ninject"))
                .matches("^[A-Za-z0-9._-]{1,64}$")
                .isNotEqualTo("bad id\r\ninject");

        MvcResult invalidRes = mockMvc.perform(get("/actuator/health").header("X-Request-Id", "bad id!@#"))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(invalidRes.getResponse().getHeader("X-Request-Id"))
                .matches("^[A-Za-z0-9._-]{1,64}$")
                .isNotEqualTo("bad id!@#");

        String oversized = "a".repeat(65);
        MvcResult oversizedRes = mockMvc.perform(get("/actuator/health").header("X-Request-Id", oversized))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(oversizedRes.getResponse().getHeader("X-Request-Id")).hasSizeLessThanOrEqualTo(64);

        // 4. Prometheus metrics endpoint exposes DevPulse & HTTP metrics
        assertThat(meterRegistry.find("devpulse.rate_limit.rejected").counter()).isNotNull();
        MvcResult promRes = mockMvc.perform(get("/actuator/prometheus").accept(MediaType.TEXT_PLAIN))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(promRes.getResponse().getContentAsString()).contains("devpulse_rate_limit_rejected_total");
    }
}
