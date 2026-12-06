package com.devpulse.backend.github.webhook;

import com.devpulse.backend.github.config.GitHubProperties;
import com.devpulse.backend.github.exception.InvalidWebhookSignatureException;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * Verifies GitHub {@code X-Hub-Signature-256} HMAC-SHA256 webhook signatures in constant time.
 */
@Component
public class GitHubSignatureVerifier {

    private static final String HMAC_SHA256 = "HmacSHA256";
    private static final String SIGNATURE_PREFIX = "sha256=";

    private final byte[] secretBytes;

    public GitHubSignatureVerifier(GitHubProperties properties) {
        this.secretBytes = properties.getWebhookSecret().trim().getBytes(StandardCharsets.UTF_8);
    }

    public void verifyOrThrow(byte[] rawPayload, String signatureHeader) {
        if (rawPayload == null || signatureHeader == null || !signatureHeader.startsWith(SIGNATURE_PREFIX)) {
            throw new InvalidWebhookSignatureException("Missing or invalid webhook signature");
        }

        String providedHex = signatureHeader.substring(SIGNATURE_PREFIX.length()).trim();
        if (providedHex.length() != 64) {
            throw new InvalidWebhookSignatureException("Missing or invalid webhook signature");
        }

        byte[] expectedDigest = computeHmacSha256(rawPayload);
        String expectedHex = HexFormat.of().formatHex(expectedDigest);

        boolean matches = MessageDigest.isEqual(
                expectedHex.getBytes(StandardCharsets.UTF_8),
                providedHex.toLowerCase().getBytes(StandardCharsets.UTF_8)
        );
        if (!matches) {
            throw new InvalidWebhookSignatureException("Invalid webhook signature");
        }
    }

    private byte[] computeHmacSha256(byte[] payload) {
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            mac.init(new SecretKeySpec(secretBytes, HMAC_SHA256));
            return mac.doFinal(payload);
        } catch (NoSuchAlgorithmException | InvalidKeyException ex) {
            throw new IllegalStateException("Unable to compute HMAC-SHA256 signature", ex);
        }
    }
}
