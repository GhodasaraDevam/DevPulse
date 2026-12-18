package com.devpulse.backend.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.devpulse.backend.auth.security.RateLimitFilter;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "app.outbox.enabled=false",
                "app.websocket.bridge-enabled=false",
                "app.notification.consumer-enabled=false",
                "app.github.worker-enabled=false",
                "app.rate-limit.enabled=true",
                "app.rate-limit.auth-max-requests=3",
                "app.rate-limit.auth-window-seconds=60",
                "app.rate-limit.webhook-pre-verify-max-requests=10",
                "app.rate-limit.webhook-max-requests=2",
                "app.rate-limit.webhook-window-seconds=60",
                "server.forward-headers-strategy=native",
                // Only trust a dedicated proxy IP, NOT 127.0.0.1, to prove untrusted clients cannot spoof XFF
                "server.tomcat.remoteip.internal-proxies=10\\.0\\.0\\.99"
        }
)
@ActiveProfiles("dev")
class Phase172BTrustBoundaryAndWebhookIntegrationTest {

    private static final String DEV_WEBHOOK_SECRET = "devpulse-local-dev-github-webhook-secret-change-in-prod";

    @LocalServerPort
    private int port;

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();
        jdbcTemplate.execute("DELETE FROM rate_limit_buckets");
        jdbcTemplate.execute("DELETE FROM github_webhook_deliveries");
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.execute("DELETE FROM rate_limit_buckets");
        jdbcTemplate.execute("DELETE FROM github_webhook_deliveries");
    }

    @Test
    void forgedForwardedHeadersCannotRotateRateLimitIdentityAgainstRealTomcat() throws Exception {
        HttpClient client = HttpClient.newHttpClient();
        URI loginUri = URI.create("http://127.0.0.1:" + port + "/api/v1/auth/login");
        String body = "{\"email\":\"nobody@devpulse.local\",\"password\":\"wrong\"}";

        // 1. No forwarded headers
        HttpResponse<String> r1 = client.send(
                HttpRequest.newBuilder(loginUri)
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(r1.statusCode()).isNotEqualTo(429);

        // 2. Forged single X-Forwarded-For
        HttpResponse<String> r2 = client.send(
                HttpRequest.newBuilder(loginUri)
                        .header("Content-Type", "application/json")
                        .header("X-Forwarded-For", "203.0.113.10")
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(r2.statusCode()).isNotEqualTo(429);

        // 3. Forged comma-separated X-Forwarded-For + Forwarded header
        HttpResponse<String> r3 = client.send(
                HttpRequest.newBuilder(loginUri)
                        .header("Content-Type", "application/json")
                        .header("X-Forwarded-For", "203.0.113.11, 198.51.100.22")
                        .header("Forwarded", "for=203.0.113.12;proto=https")
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(r3.statusCode()).isNotEqualTo(429);

        // 4. 4th request with yet another forged X-Forwarded-For must hit the SAME 127.0.0.1 bucket -> 429
        HttpResponse<String> r4 = client.send(
                HttpRequest.newBuilder(loginUri)
                        .header("Content-Type", "application/json")
                        .header("X-Forwarded-For", "198.51.100.99")
                        .header("Forwarded", "for=198.51.100.99")
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(r4.statusCode()).isEqualTo(429);
        assertThat(r4.headers().firstValue("Retry-After")).isPresent();
    }

    @Test
    void rateLimitKeysAreBoundedAcrossLongAndUnknownAuthPaths() throws Exception {
        assertThat(RateLimitFilter.resolveAuthRouteGroup("/api/v1/auth/login")).isEqualTo("auth:login");
        assertThat(RateLimitFilter.resolveAuthRouteGroup("/api/v1/auth/register")).isEqualTo("auth:register");
        assertThat(RateLimitFilter.resolveAuthRouteGroup("/api/v1/auth/refresh")).isEqualTo("auth:refresh");
        assertThat(RateLimitFilter.resolveAuthRouteGroup("/api/v1/auth/logout")).isEqualTo("auth:logout");
        assertThat(RateLimitFilter.resolveAuthRouteGroup("/api/v1/auth/unknown")).isEqualTo("auth:other");

        String veryLongPath = "/api/v1/auth/" + "x".repeat(280);
        for (int i = 0; i < 3; i++) {
            mockMvc.perform(post(veryLongPath)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{}"))
                    .andExpect(header().exists("X-RateLimit-Limit"));
        }

        // Another unknown auth path shares the bounded `auth:other` bucket and triggers 429
        mockMvc.perform(post("/api/v1/auth/another-unknown-endpoint")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));

        Integer bucketCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM rate_limit_buckets WHERE bucket_key LIKE 'auth:other:%'",
                Integer.class
        );
        assertThat(bucketCount).isEqualTo(1);
    }

    @Test
    void invalidWebhookSignaturesDoNotConsumeVerifiedWebhookQuotaAndDuplicatesRemainIdempotent() throws Exception {
        byte[] payload = "{\"ref\":\"refs/heads/main\"}".getBytes(StandardCharsets.UTF_8);
        String validSig = sign(payload, DEV_WEBHOOK_SECRET);

        // 1. Send 5 invalid-signature requests (within pre-verify limit=10, > verified limit=2)
        for (int i = 0; i < 5; i++) {
            mockMvc.perform(post("/api/v1/webhooks/github")
                            .contentType(MediaType.APPLICATION_JSON)
                            .header("X-Hub-Signature-256", "sha256=deadbeef")
                            .header("X-GitHub-Delivery", "bad-" + i)
                            .header("X-GitHub-Event", "push")
                            .content(payload))
                    .andExpect(status().isUnauthorized());
        }

        // Verified quota must still be untouched (0 rows)
        Integer verifiedCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM rate_limit_buckets WHERE bucket_key LIKE 'webhook:github:verified:%'",
                Integer.class
        );
        assertThat(verifiedCount).isZero();

        // 2. Send valid delivery #1 -> accepted, and duplicate #1 -> idempotent (consumes 2 of 2 verified slots)
        String delivery1 = "valid-" + UUID.randomUUID();
        mockMvc.perform(post("/api/v1/webhooks/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Hub-Signature-256", validSig)
                        .header("X-GitHub-Delivery", delivery1)
                        .header("X-GitHub-Event", "push")
                        .content(payload))
                .andExpect(status().isAccepted());

        mockMvc.perform(post("/api/v1/webhooks/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Hub-Signature-256", validSig)
                        .header("X-GitHub-Delivery", delivery1)
                        .header("X-GitHub-Event", "push")
                        .content(payload))
                .andExpect(status().isAccepted());

        Integer storedDeliveries = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM github_webhook_deliveries WHERE github_delivery_id = ?",
                Integer.class,
                delivery1
        );
        assertThat(storedDeliveries).isEqualTo(1);

        // 3. 3rd valid delivery exceeds verified limit (2) -> 429 + Retry-After
        mockMvc.perform(post("/api/v1/webhooks/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Hub-Signature-256", validSig)
                        .header("X-GitHub-Delivery", "valid-" + UUID.randomUUID())
                        .header("X-GitHub-Event", "push")
                        .content(payload))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(header().string("X-RateLimit-Remaining", "0"));
    }

    private static String sign(byte[] payload, String secret) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "sha256=" + HexFormat.of().formatHex(mac.doFinal(payload));
    }
}
