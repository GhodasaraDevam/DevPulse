package com.devpulse.backend.github.app;

import com.devpulse.backend.github.config.GitHubAppProperties;
import com.devpulse.backend.github.exception.GitHubAppConfigurationException;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.interfaces.RSAPrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Signs short-lived RS256 GitHub App JWTs using the configured PKCS#8 RSA private key.
 * Never logs or exposes private key material or signed JWT strings.
 */
@Component
public class GitHubAppJwtSigner {

    private static final String PKCS8_HEADER = "-----BEGIN PRIVATE KEY-----";
    private static final String PKCS8_FOOTER = "-----END PRIVATE KEY-----";
    private static final String PKCS1_HEADER = "-----BEGIN RSA PRIVATE KEY-----";
    private static final long CLOCK_SKEW_SECONDS = 60L;
    private static final long JWT_LIFETIME_SECONDS = 540L; // 9 min from now (10 min from iat)

    private final GitHubAppProperties properties;
    private final JsonMapper jsonMapper;
    private final Clock clock;
    private volatile RSAPrivateKey cachedPrivateKey;

    @Autowired
    public GitHubAppJwtSigner(GitHubAppProperties properties, JsonMapper jsonMapper) {
        this(properties, jsonMapper, Clock.systemUTC());
    }

    public GitHubAppJwtSigner(GitHubAppProperties properties, JsonMapper jsonMapper, Clock clock) {
        this.properties = properties;
        this.jsonMapper = jsonMapper;
        this.clock = clock;
    }

    /**
     * Generates a short-lived RS256 JWT for authenticating as the configured GitHub App.
     */
    public String generateAppJwt() {
        if (!properties.isEnabled()) {
            throw new GitHubAppConfigurationException("GitHub App integration is disabled");
        }
        Long appId = properties.getAppId();
        if (appId == null || appId <= 0) {
            throw new GitHubAppConfigurationException("GitHub App ID must be configured and positive");
        }

        RSAPrivateKey privateKey = getOrLoadPrivateKey();
        Instant now = clock.instant();
        long issuedAt = now.minusSeconds(CLOCK_SKEW_SECONDS).getEpochSecond();
        long expiresAt = now.plusSeconds(JWT_LIFETIME_SECONDS).getEpochSecond();

        try {
            Base64.Encoder urlEncoder = Base64.getUrlEncoder().withoutPadding();

            Map<String, Object> header = new LinkedHashMap<>();
            header.put("alg", "RS256");
            header.put("typ", "JWT");

            Map<String, Object> claims = new LinkedHashMap<>();
            claims.put("iat", issuedAt);
            claims.put("exp", expiresAt);
            claims.put("iss", String.valueOf(appId));

            String encodedHeader = urlEncoder.encodeToString(jsonMapper.writeValueAsBytes(header));
            String encodedPayload = urlEncoder.encodeToString(jsonMapper.writeValueAsBytes(claims));
            String signingInput = encodedHeader + "." + encodedPayload;

            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(privateKey);
            signature.update(signingInput.getBytes(StandardCharsets.US_ASCII));
            String encodedSignature = urlEncoder.encodeToString(signature.sign());

            return signingInput + "." + encodedSignature;
        } catch (GitHubAppConfigurationException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new GitHubAppConfigurationException("Failed to sign GitHub App JWT", ex);
        }
    }

    private RSAPrivateKey getOrLoadPrivateKey() {
        RSAPrivateKey existing = this.cachedPrivateKey;
        if (existing != null) {
            return existing;
        }
        synchronized (this) {
            if (this.cachedPrivateKey == null) {
                this.cachedPrivateKey = parsePkcs8RsaPrivateKey(properties.getPrivateKeyPem());
            }
            return this.cachedPrivateKey;
        }
    }

    private RSAPrivateKey parsePkcs8RsaPrivateKey(String rawPem) {
        if (rawPem == null || rawPem.isBlank()) {
            throw new GitHubAppConfigurationException("GitHub App private key PEM is not configured");
        }

        String normalized = rawPem.replace("\\n", "\n").trim();
        if (normalized.contains(PKCS1_HEADER)) {
            throw new GitHubAppConfigurationException(
                    "Unsupported GitHub App private key format; expected PKCS#8 RSA PEM (BEGIN PRIVATE KEY)"
            );
        }
        if (!normalized.contains(PKCS8_HEADER) || !normalized.contains(PKCS8_FOOTER)) {
            throw new GitHubAppConfigurationException(
                    "Invalid GitHub App private key PEM; expected PKCS#8 RSA PEM headers"
            );
        }

        String base64Body = normalized
                .replace(PKCS8_HEADER, "")
                .replace(PKCS8_FOOTER, "")
                .replaceAll("\\s+", "");
        if (base64Body.isEmpty()) {
            throw new GitHubAppConfigurationException("Invalid GitHub App private key PEM; key body is empty");
        }

        try {
            byte[] derBytes = Base64.getDecoder().decode(base64Body);
            PKCS8EncodedKeySpec keySpec = new PKCS8EncodedKeySpec(derBytes);
            PrivateKey key = KeyFactory.getInstance("RSA").generatePrivate(keySpec);
            if (!(key instanceof RSAPrivateKey rsaKey)) {
                throw new GitHubAppConfigurationException("Configured GitHub App private key is not an RSA key");
            }
            return rsaKey;
        } catch (GitHubAppConfigurationException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new GitHubAppConfigurationException("Invalid or unsupported PKCS#8 RSA private key PEM");
        }
    }
}
