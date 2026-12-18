package com.devpulse.backend.github.controller;

import com.devpulse.backend.auth.security.PostgresRateLimiterService;
import com.devpulse.backend.auth.security.RateLimitFilter;
import com.devpulse.backend.auth.security.RateLimitProperties;
import com.devpulse.backend.github.config.GitHubProperties;
import com.devpulse.backend.github.dto.GitHubWebhookResponse;
import com.devpulse.backend.github.exception.InvalidWebhookPayloadException;
import com.devpulse.backend.github.service.GitHubWebhookService;
import com.devpulse.backend.github.webhook.GitHubSignatureVerifier;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public GitHub webhook receiver protected by mandatory HMAC-SHA256 signature verification.
 */
@RestController
@RequestMapping("/api/v1/webhooks/github")
public class GitHubWebhookController {

    private final GitHubSignatureVerifier signatureVerifier;
    private final GitHubWebhookService webhookService;
    private final GitHubProperties properties;
    private final PostgresRateLimiterService rateLimiterService;
    private final RateLimitProperties rateLimitProperties;
    private final Counter verifiedWebhookRejectedCounter;

    public GitHubWebhookController(
            GitHubSignatureVerifier signatureVerifier,
            GitHubWebhookService webhookService,
            GitHubProperties properties,
            PostgresRateLimiterService rateLimiterService,
            RateLimitProperties rateLimitProperties,
            ObjectProvider<MeterRegistry> meterRegistryProvider
    ) {
        this.signatureVerifier = signatureVerifier;
        this.webhookService = webhookService;
        this.properties = properties;
        this.rateLimiterService = rateLimiterService;
        this.rateLimitProperties = rateLimitProperties;
        MeterRegistry registry = meterRegistryProvider.getIfAvailable();
        this.verifiedWebhookRejectedCounter = registry != null
                ? Counter.builder("devpulse.rate_limit.rejected")
                        .description("Number of verified webhook requests rejected by rate limiting")
                        .tag("scope", "webhook")
                        .register(registry)
                : null;
    }

    @PostMapping
    public ResponseEntity<?> receiveWebhook(
            HttpServletRequest httpRequest,
            @RequestBody(required = false) byte[] rawBody,
            @RequestHeader(value = "X-Hub-Signature-256", required = false) String signature256,
            @RequestHeader(value = "X-GitHub-Delivery", required = false) String deliveryId,
            @RequestHeader(value = "X-GitHub-Event", required = false) String eventType
    ) {
        if (rawBody == null || rawBody.length == 0) {
            throw new InvalidWebhookPayloadException("Webhook payload must not be empty");
        }
        if (rawBody.length > properties.getMaxWebhookPayloadBytes()) {
            throw new InvalidWebhookPayloadException("Webhook payload exceeds maximum allowed size");
        }

        // Verify HMAC-SHA256 signature over exact raw bytes BEFORE consuming the verified webhook quota
        signatureVerifier.verifyOrThrow(rawBody, signature256);

        if (rateLimitProperties.isEnabled()) {
            String clientIp = RateLimitFilter.sanitizeIp(httpRequest.getRemoteAddr());
            PostgresRateLimiterService.RateLimitDecision decision = rateLimiterService.checkAndIncrement(
                    "webhook:github:verified:" + clientIp,
                    rateLimitProperties.getWebhookMaxRequests(),
                    rateLimitProperties.getWebhookWindowSeconds()
            );
            if (!decision.allowed()) {
                if (verifiedWebhookRejectedCounter != null) {
                    verifiedWebhookRejectedCounter.increment();
                }
                return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                        .header("Retry-After", String.valueOf(decision.retryAfterSeconds()))
                        .header("X-RateLimit-Limit", String.valueOf(decision.limit()))
                        .header("X-RateLimit-Remaining", "0")
                        .body(Map.of(
                                "error", "rate_limited",
                                "message", "Verified webhook rate limit exceeded; please retry later"
                        ));
            }
        }

        if (deliveryId == null || deliveryId.isBlank() || deliveryId.length() > 255) {
            throw new InvalidWebhookPayloadException("Missing or invalid X-GitHub-Delivery header");
        }
        if (eventType == null || eventType.isBlank() || eventType.length() > 100) {
            throw new InvalidWebhookPayloadException("Missing or invalid X-GitHub-Event header");
        }

        GitHubWebhookResponse response = webhookService.ingestWebhook(
                deliveryId.trim(),
                eventType.trim(),
                rawBody
        );
        return ResponseEntity.accepted().body(response);
    }
}
