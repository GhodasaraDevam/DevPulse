package com.devpulse.backend.github.controller;

import com.devpulse.backend.github.config.GitHubProperties;
import com.devpulse.backend.github.dto.GitHubWebhookResponse;
import com.devpulse.backend.github.exception.InvalidWebhookPayloadException;
import com.devpulse.backend.github.service.GitHubWebhookService;
import com.devpulse.backend.github.webhook.GitHubSignatureVerifier;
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

    public GitHubWebhookController(
            GitHubSignatureVerifier signatureVerifier,
            GitHubWebhookService webhookService,
            GitHubProperties properties
    ) {
        this.signatureVerifier = signatureVerifier;
        this.webhookService = webhookService;
        this.properties = properties;
    }

    @PostMapping
    public ResponseEntity<GitHubWebhookResponse> receiveWebhook(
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

        // Verify HMAC-SHA256 signature over exact raw bytes BEFORE deserializing or processing payload
        signatureVerifier.verifyOrThrow(rawBody, signature256);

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
