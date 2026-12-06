package com.devpulse.backend.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.devpulse.backend.auth.entity.RefreshToken;
import com.devpulse.backend.auth.repository.RefreshTokenRepository;
import com.devpulse.backend.auth.security.AuthProperties;
import com.devpulse.backend.auth.security.TokenService;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.user.repository.UserRepository;
import com.devpulse.backend.workspace.repository.WorkspaceRepository;
import jakarta.servlet.http.Cookie;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
@ActiveProfiles("dev")
@Import(AuthControllerIntegrationTest.TestProtectedEndpointsConfig.class)
class AuthControllerIntegrationTest {

    private static final String TEST_EMAIL = "auth.test.user@devpulse.local";
    private static final String TEST_PASSWORD = "StrongPassword123";
    private static final String ALLOWED_ORIGIN = "http://localhost:5173";

    @TestConfiguration
    static class TestProtectedEndpointsConfig {
        @RestController
        static class TestProtectedController {
            @GetMapping("/api/v1/test-protected/ping")
            public Map<String, String> ping() {
                return Map.of("status", "ok");
            }
        }
    }

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private JwtEncoder jwtEncoder;

    @Autowired
    private AuthProperties authProperties;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();
        cleanupTestUser();
    }

    @AfterEach
    void tearDown() {
        cleanupTestUser();
    }

    private void cleanupTestUser() {
        userRepository.findByEmailIgnoreCase(TEST_EMAIL).ifPresent(user -> {
            List<RefreshToken> tokens = refreshTokenRepository.findAll().stream()
                    .filter(t -> t.getUser().getId().equals(user.getId()))
                    .toList();
            refreshTokenRepository.deleteAll(tokens);
            userRepository.delete(user);
        });
    }

    @Test
    void registerSuccessHashesPasswordSetsHttpOnlyCookieAndDoesNotCreateWorkspace() throws Exception {
        long workspacesBefore = workspaceRepository.count();

        MvcResult result = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "fullName": "Alice Developer",
                                  "email": "Auth.Test.User@DevPulse.local",
                                  "password": "%s"
                                }
                                """.formatted(TEST_PASSWORD)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(authProperties.getJwt().getAccessTokenExpirationSeconds()))
                .andExpect(jsonPath("$.user.email").value(TEST_EMAIL))
                .andExpect(jsonPath("$.user.fullName").value("Alice Developer"))
                .andExpect(jsonPath("$.user.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.refreshToken").doesNotExist())
                .andExpect(header().exists(HttpHeaders.SET_COOKIE))
                .andReturn();

        String setCookie = result.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        assertThat(setCookie)
                .contains(authProperties.getRefreshToken().getCookieName() + "=")
                .contains("HttpOnly")
                .contains("SameSite=Lax")
                .contains("Path=/api/v1/auth");

        User saved = userRepository.findByEmailIgnoreCase(TEST_EMAIL).orElseThrow();
        assertThat(saved.isActive()).isTrue();
        assertThat(saved.getPasswordHash()).isNotEqualTo(TEST_PASSWORD);
        assertThat(passwordEncoder.matches(TEST_PASSWORD, saved.getPasswordHash())).isTrue();
        assertThat(workspaceRepository.count()).isEqualTo(workspacesBefore);
    }

    @Test
    void registerRejectsDuplicateEmailCaseInsensitively() throws Exception {
        registerTestUser();

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "fullName": "Duplicate User",
                                  "email": "AUTH.TEST.USER@DEVPULSE.LOCAL",
                                  "password": "%s"
                                }
                                """.formatted(TEST_PASSWORD)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("conflict"));
    }

    @Test
    void loginSuccessStoresHashedRefreshTokenAndSetsCookie() throws Exception {
        registerTestUser();

        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "%s",
                                  "password": "%s"
                                }
                                """.formatted(TEST_EMAIL, TEST_PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.user.email").value(TEST_EMAIL))
                .andExpect(jsonPath("$.refreshToken").doesNotExist())
                .andReturn();

        String rawRefreshToken = extractCookieValue(result.getResponse().getHeader(HttpHeaders.SET_COOKIE));
        assertThat(rawRefreshToken).isNotBlank();
        String expectedHash = tokenService.hashRefreshToken(rawRefreshToken);
        assertThat(refreshTokenRepository.findByTokenHash(expectedHash)).isPresent();
        assertThat(refreshTokenRepository.findByTokenHash(rawRefreshToken)).isEmpty();
    }

    @Test
    void loginRejectsInvalidPasswordAndUnknownEmailWithGenericMessage() throws Exception {
        registerTestUser();

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "%s",
                                  "password": "WrongPassword123"
                                }
                                """.formatted(TEST_EMAIL)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("unauthorized"))
                .andExpect(jsonPath("$.message").value("Invalid email or password"));

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "nonexistent@devpulse.local",
                                  "password": "WrongPassword123"
                                }
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("unauthorized"))
                .andExpect(jsonPath("$.message").value("Invalid email or password"));
    }

    @Test
    void protectedMeEndpointRequiresValidJwtAndRejectsInvalidTokens() throws Exception {
        mockMvc.perform(get("/api/v1/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("unauthorized"));

        mockMvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer invalid.jwt.token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("unauthorized"));

        String unsignedJwt = "eyJhbGciOiJub25lIn0.eyJzdWIiOiIwMDAwMDAwMC0wMDAwLTAwMDAtMDAwMC0wMDAwMDAwMDAwMDEifQ.";
        mockMvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + unsignedJwt))
                .andExpect(status().isUnauthorized());

        MvcResult loginResult = registerTestUser();
        String accessToken = extractJsonField(loginResult.getResponse().getContentAsString(), "accessToken");

        mockMvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(TEST_EMAIL))
                .andExpect(jsonPath("$.fullName").value("Alice Developer"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
    }

    @Test
    void refreshRotatesTokenAndDetectsReuseOfRevokedToken() throws Exception {
        MvcResult registerResult = registerTestUser();
        String initialCookieValue = extractCookieValue(registerResult.getResponse().getHeader(HttpHeaders.SET_COOKIE));

        MvcResult refreshResult = mockMvc.perform(post("/api/v1/auth/refresh")
                        .header("Origin", ALLOWED_ORIGIN)
                        .cookie(new Cookie(authProperties.getRefreshToken().getCookieName(), initialCookieValue)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.user.email").value(TEST_EMAIL))
                .andReturn();

        String rotatedCookieValue = extractCookieValue(refreshResult.getResponse().getHeader(HttpHeaders.SET_COOKIE));
        assertThat(rotatedCookieValue).isNotBlank().isNotEqualTo(initialCookieValue);

        RefreshToken oldToken = refreshTokenRepository.findByTokenHash(tokenService.hashRefreshToken(initialCookieValue))
                .orElseThrow();
        RefreshToken newToken = refreshTokenRepository.findByTokenHash(tokenService.hashRefreshToken(rotatedCookieValue))
                .orElseThrow();
        assertThat(oldToken.isRevoked()).isTrue();
        assertThat(oldToken.getReplacedByTokenId()).isEqualTo(newToken.getId());
        assertThat(newToken.isRevoked()).isFalse();

        // Reuse of old revoked token must fail AND revoke the entire token family
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .header("Origin", ALLOWED_ORIGIN)
                        .cookie(new Cookie(authProperties.getRefreshToken().getCookieName(), initialCookieValue)))
                .andExpect(status().isUnauthorized());

        RefreshToken compromisedFamilyToken = refreshTokenRepository
                .findByTokenHash(tokenService.hashRefreshToken(rotatedCookieValue))
                .orElseThrow();
        assertThat(compromisedFamilyToken.isRevoked()).isTrue();

        mockMvc.perform(post("/api/v1/auth/refresh")
                        .header("Origin", ALLOWED_ORIGIN)
                        .cookie(new Cookie(authProperties.getRefreshToken().getCookieName(), rotatedCookieValue)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void concurrentRefreshRequestsSerializeAndTriggerReuseDetection() throws Exception {
        MvcResult registerResult = registerTestUser();
        String initialCookieValue = extractCookieValue(registerResult.getResponse().getHeader(HttpHeaders.SET_COOKIE));
        RefreshToken initialToken = refreshTokenRepository
                .findByTokenHash(tokenService.hashRefreshToken(initialCookieValue))
                .orElseThrow();
        UUID familyId = initialToken.getFamilyId();

        CountDownLatch readyLatch = new CountDownLatch(2);
        CountDownLatch startLatch = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);

        Callable<Integer> refreshTask = () -> {
            readyLatch.countDown();
            assertThat(startLatch.await(5, TimeUnit.SECONDS)).isTrue();
            MvcResult res = mockMvc.perform(post("/api/v1/auth/refresh")
                            .header("Origin", ALLOWED_ORIGIN)
                            .cookie(new Cookie(authProperties.getRefreshToken().getCookieName(), initialCookieValue)))
                    .andReturn();
            return res.getResponse().getStatus();
        };

        try {
            Future<Integer> future1 = executor.submit(refreshTask);
            Future<Integer> future2 = executor.submit(refreshTask);

            assertThat(readyLatch.await(5, TimeUnit.SECONDS)).isTrue();
            startLatch.countDown();

            int status1 = future1.get(10, TimeUnit.SECONDS);
            int status2 = future2.get(10, TimeUnit.SECONDS);

            List<Integer> statuses = List.of(status1, status2);
            assertThat(statuses).containsExactlyInAnyOrder(200, 401);

            // Second request detected reuse on the locked row and revoked the entire family
            List<RefreshToken> familyTokens = refreshTokenRepository.findAll().stream()
                    .filter(t -> t.getFamilyId().equals(familyId))
                    .toList();
            assertThat(familyTokens).hasSize(2);
            assertThat(familyTokens).allMatch(RefreshToken::isRevoked);

            // Original token cannot be reused
            mockMvc.perform(post("/api/v1/auth/refresh")
                            .header("Origin", ALLOWED_ORIGIN)
                            .cookie(new Cookie(authProperties.getRefreshToken().getCookieName(), initialCookieValue)))
                    .andExpect(status().isUnauthorized());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void logoutRevokesSessionAndClearsCookie() throws Exception {
        MvcResult registerResult = registerTestUser();
        String cookieValue = extractCookieValue(registerResult.getResponse().getHeader(HttpHeaders.SET_COOKIE));

        MvcResult logoutResult = mockMvc.perform(post("/api/v1/auth/logout")
                        .header("Origin", ALLOWED_ORIGIN)
                        .cookie(new Cookie(authProperties.getRefreshToken().getCookieName(), cookieValue)))
                .andExpect(status().isOk())
                .andExpect(header().exists(HttpHeaders.SET_COOKIE))
                .andReturn();

        String clearedCookie = logoutResult.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        assertThat(clearedCookie).contains("Max-Age=0");

        mockMvc.perform(post("/api/v1/auth/refresh")
                        .header("Origin", ALLOWED_ORIGIN)
                        .cookie(new Cookie(authProperties.getRefreshToken().getCookieName(), cookieValue)))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/v1/auth/logout")
                        .header("Origin", ALLOWED_ORIGIN))
                .andExpect(status().isOk());
    }

    @Test
    void disabledUserIsRejectedAcrossLoginRefreshAndAllProtectedEndpoints() throws Exception {
        MvcResult registerResult = registerTestUser();
        String accessToken = extractJsonField(registerResult.getResponse().getContentAsString(), "accessToken");
        String cookieValue = extractCookieValue(registerResult.getResponse().getHeader(HttpHeaders.SET_COOKIE));

        // Active user can access arbitrary protected route
        mockMvc.perform(get("/api/v1/test-protected/ping")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"));

        User user = userRepository.findByEmailIgnoreCase(TEST_EMAIL).orElseThrow();
        user.setActive(false);
        userRepository.save(user);

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "%s",
                                  "password": "%s"
                                }
                                """.formatted(TEST_EMAIL, TEST_PASSWORD)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Invalid email or password"));

        mockMvc.perform(post("/api/v1/auth/refresh")
                        .header("Origin", ALLOWED_ORIGIN)
                        .cookie(new Cookie(authProperties.getRefreshToken().getCookieName(), cookieValue)))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isUnauthorized());

        // Disabled user is also rejected on protected route that does not manually query UserRepository
        mockMvc.perform(get("/api/v1/test-protected/ping")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("unauthorized"));
    }

    @Test
    void signedJwtWithNonUuidSubjectReturns401() throws Exception {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(authProperties.getJwt().getIssuer())
                .issuedAt(now)
                .expiresAt(now.plusSeconds(300))
                .subject("not-a-valid-uuid")
                .build();
        String tokenWithBadSubject = jwtEncoder
                .encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();

        mockMvc.perform(get("/api/v1/test-protected/ping")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenWithBadSubject))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("unauthorized"));
    }

    @Test
    void csrfOriginAndRefererValidationEnforcedStrictlyOnRefreshAndLogout() throws Exception {
        MvcResult registerResult = registerTestUser();
        String cookieValue = extractCookieValue(registerResult.getResponse().getHeader(HttpHeaders.SET_COOKIE));
        Cookie cookie = new Cookie(authProperties.getRefreshToken().getCookieName(), cookieValue);

        // Missing both Origin and Referer on refresh -> 403
        mockMvc.perform(post("/api/v1/auth/refresh").cookie(cookie))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("forbidden"));

        // Missing both Origin and Referer on logout -> 403
        mockMvc.perform(post("/api/v1/auth/logout").cookie(cookie))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("forbidden"));

        // Untrusted Origin -> 403
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .header("Origin", "https://evil.example")
                        .cookie(cookie))
                .andExpect(status().isForbidden());

        // Untrusted Referer -> 403
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .header("Referer", "https://evil.example/attack.html")
                        .cookie(cookie))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("forbidden"));

        // Malformed Referer -> 403
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .header("Referer", "not a valid uri")
                        .cookie(cookie))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("forbidden"));

        // Valid Origin with conflicting/untrusted Referer -> 403
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .header("Origin", ALLOWED_ORIGIN)
                        .header("Referer", "https://evil.example/page")
                        .cookie(cookie))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("forbidden"));

        // Invalid Origin with valid Referer -> 403
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .header("Origin", "https://evil.example")
                        .header("Referer", ALLOWED_ORIGIN + "/dashboard")
                        .cookie(cookie))
                .andExpect(status().isForbidden());

        // Valid Origin and valid Referer -> 200
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .header("Origin", ALLOWED_ORIGIN)
                        .header("Referer", ALLOWED_ORIGIN + "/dashboard")
                        .cookie(cookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty());
    }

    private MvcResult registerTestUser() throws Exception {
        return mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "fullName": "Alice Developer",
                                  "email": "%s",
                                  "password": "%s"
                                }
                                """.formatted(TEST_EMAIL, TEST_PASSWORD)))
                .andExpect(status().isCreated())
                .andReturn();
    }

    private String extractCookieValue(String setCookieHeader) {
        assertThat(setCookieHeader).isNotNull();
        String cookieName = authProperties.getRefreshToken().getCookieName();
        Matcher matcher = Pattern.compile(Pattern.quote(cookieName) + "=([^;]+)").matcher(setCookieHeader);
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }

    private String extractJsonField(String json, String fieldName) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(fieldName) + "\":\"([^\"]+)\"").matcher(json);
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }
}
