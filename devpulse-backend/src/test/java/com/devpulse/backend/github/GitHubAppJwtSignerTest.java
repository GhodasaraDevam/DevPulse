package com.devpulse.backend.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.devpulse.backend.github.app.GitHubAppJwtSigner;
import com.devpulse.backend.github.config.GitHubAppProperties;
import com.devpulse.backend.github.exception.GitHubAppConfigurationException;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

class GitHubAppJwtSignerTest {

    private static KeyPair rsaKeyPair;
    private static String pkcs8Pem;
    private static KeyPair ecKeyPair;
    private static String ecPkcs8Pem;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @BeforeAll
    static void generateTestKeys() throws Exception {
        KeyPairGenerator rsaGen = KeyPairGenerator.getInstance("RSA");
        rsaGen.initialize(2048);
        rsaKeyPair = rsaGen.generateKeyPair();
        String rsaBase64 = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                .encodeToString(rsaKeyPair.getPrivate().getEncoded());
        pkcs8Pem = "-----BEGIN PRIVATE KEY-----\n" + rsaBase64 + "\n-----END PRIVATE KEY-----";

        KeyPairGenerator ecGen = KeyPairGenerator.getInstance("EC");
        ecGen.initialize(256);
        ecKeyPair = ecGen.generateKeyPair();
        String ecBase64 = Base64.getEncoder().encodeToString(ecKeyPair.getPrivate().getEncoded());
        ecPkcs8Pem = "-----BEGIN PRIVATE KEY-----\n" + ecBase64 + "\n-----END PRIVATE KEY-----";
    }

    @Test
    void generatesValidRs256JwtWithIssuerClockSkewAndBoundedExpiry() throws Exception {
        Instant fixedNow = Instant.parse("2026-12-12T12:00:00Z");
        Clock fixedClock = Clock.fixed(fixedNow, ZoneOffset.UTC);

        GitHubAppProperties props = new GitHubAppProperties();
        props.setEnabled(true);
        props.setAppId(123456L);
        props.setAppSlug("devpulse-test");
        props.setPrivateKeyPem(pkcs8Pem.replace("\n", "\\n"));

        GitHubAppJwtSigner signer = new GitHubAppJwtSigner(props, jsonMapper, fixedClock);
        String jwt = signer.generateAppJwt();

        String[] parts = jwt.split("\\.");
        assertThat(parts).hasSize(3);

        Base64.Decoder decoder = Base64.getUrlDecoder();
        Map<String, Object> header = jsonMapper.readValue(decoder.decode(parts[0]), new TypeReference<>() {});
        Map<String, Object> claims = jsonMapper.readValue(decoder.decode(parts[1]), new TypeReference<>() {});

        assertThat(header.get("alg")).isEqualTo("RS256");
        assertThat(header.get("typ")).isEqualTo("JWT");
        assertThat(claims.get("iss")).isEqualTo("123456");

        long iat = ((Number) claims.get("iat")).longValue();
        long exp = ((Number) claims.get("exp")).longValue();
        assertThat(iat).isEqualTo(fixedNow.minusSeconds(60).getEpochSecond());
        assertThat(exp).isEqualTo(fixedNow.plusSeconds(540).getEpochSecond());
        assertThat(exp - iat).isLessThanOrEqualTo(600L);

        Signature verifier = Signature.getInstance("SHA256withRSA");
        verifier.initVerify(rsaKeyPair.getPublic());
        verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
        assertThat(verifier.verify(decoder.decode(parts[2]))).isTrue();
    }

    @Test
    void rejectsInvalidUnsupportedAndMissingKeysWithoutExposingKeyMaterial() {
        GitHubAppProperties props = new GitHubAppProperties();
        props.setEnabled(true);
        props.setAppId(123456L);
        props.setAppSlug("devpulse-test");

        String pkcs1Fake = "-----BEGIN RSA PRIVATE KEY-----\nSECRET_BODY_DO_NOT_LEAK\n-----END RSA PRIVATE KEY-----";
        props.setPrivateKeyPem(pkcs1Fake);
        GitHubAppJwtSigner pkcs1Signer = new GitHubAppJwtSigner(props, jsonMapper);
        assertThatThrownBy(pkcs1Signer::generateAppJwt)
                .isInstanceOf(GitHubAppConfigurationException.class)
                .hasMessageContaining("PKCS#8")
                .hasMessageNotContaining("SECRET_BODY_DO_NOT_LEAK");

        props.setPrivateKeyPem("NOT_A_PEM_SECRET_VALUE");
        GitHubAppJwtSigner badPemSigner = new GitHubAppJwtSigner(props, jsonMapper);
        assertThatThrownBy(badPemSigner::generateAppJwt)
                .isInstanceOf(GitHubAppConfigurationException.class)
                .hasMessageNotContaining("NOT_A_PEM_SECRET_VALUE");

        props.setPrivateKeyPem(ecPkcs8Pem);
        GitHubAppJwtSigner ecSigner = new GitHubAppJwtSigner(props, jsonMapper);
        assertThatThrownBy(ecSigner::generateAppJwt)
                .isInstanceOf(GitHubAppConfigurationException.class);

        props.setEnabled(false);
        props.setPrivateKeyPem(pkcs8Pem);
        GitHubAppJwtSigner disabledSigner = new GitHubAppJwtSigner(props, jsonMapper);
        assertThatThrownBy(disabledSigner::generateAppJwt)
                .isInstanceOf(GitHubAppConfigurationException.class)
                .hasMessageContaining("disabled");
    }
}
