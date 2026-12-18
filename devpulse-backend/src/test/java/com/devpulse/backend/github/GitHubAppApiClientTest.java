package com.devpulse.backend.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.devpulse.backend.github.app.GitHubAppApiClient;
import com.devpulse.backend.github.app.GitHubAppInstallationInfo;
import com.devpulse.backend.github.app.GitHubAppJwtSigner;
import com.devpulse.backend.github.app.GitHubInstallationRepositoryPage;
import com.devpulse.backend.github.app.GitHubInstallationToken;
import com.devpulse.backend.github.config.GitHubAppProperties;
import com.devpulse.backend.github.exception.GitHubAppApiException;
import com.devpulse.backend.github.exception.GitHubAppApiException.ErrorType;
import java.net.SocketTimeoutException;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

class GitHubAppApiClientTest {

    private MockRestServiceServer mockServer;
    private GitHubAppJwtSigner jwtSigner;
    private GitHubAppApiClient apiClient;

    @BeforeEach
    void setUp() {
        GitHubAppProperties props = new GitHubAppProperties();
        props.setEnabled(true);
        props.setAppId(12345L);
        props.setAppSlug("devpulse-app");
        props.setPrivateKeyPem("SYNTHETIC-TEST-PEM");
        props.setApiBaseUrl("https://api.github.com");
        props.setApiVersion("2022-11-28");

        jwtSigner = mock(GitHubAppJwtSigner.class);
        when(jwtSigner.generateAppJwt()).thenReturn("fake.app.jwt");

        RestClient.Builder builder = RestClient.builder();
        mockServer = MockRestServiceServer.bindTo(builder).build();
        apiClient = new GitHubAppApiClient(builder, props, jwtSigner, JsonMapper.builder().build());
    }

    @Test
    void getInstallationUsesAppJwtAndMapsMetadata() {
        mockServer.expect(requestTo("https://api.github.com/app/installations/987654"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer fake.app.jwt"))
                .andExpect(header(HttpHeaders.ACCEPT, "application/vnd.github+json"))
                .andExpect(header("X-GitHub-Api-Version", "2022-11-28"))
                .andRespond(withSuccess("""
                        {
                          "id": 987654,
                          "account": { "login": "devpulse-org", "type": "Organization" },
                          "suspended_at": null,
                          "permissions": { "metadata": "read", "pull_requests": "read" }
                        }
                        """, MediaType.APPLICATION_JSON));

        GitHubAppInstallationInfo info = apiClient.getInstallation(987654L);
        assertThat(info.id()).isEqualTo(987654L);
        assertThat(info.accountLogin()).isEqualTo("devpulse-org");
        assertThat(info.accountType()).isEqualTo("Organization");
        assertThat(info.suspended()).isFalse();
        assertThat(info.permissions()).containsEntry("metadata", "read").containsEntry("pull_requests", "read");
        mockServer.verify();
    }

    @Test
    void createInstallationAccessTokenUsesAppJwtAndMapsToken() {
        mockServer.expect(requestTo("https://api.github.com/app/installations/987654/access_tokens"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer fake.app.jwt"))
                .andRespond(withSuccess("""
                        {
                          "token": "ghs_fake_install_token",
                          "expires_at": "2026-12-12T13:00:00Z"
                        }
                        """, MediaType.APPLICATION_JSON));

        GitHubInstallationToken token = apiClient.createInstallationAccessToken(987654L);
        assertThat(token.token()).isEqualTo("ghs_fake_install_token");
        assertThat(token.expiresAt()).isEqualTo(Instant.parse("2026-12-12T13:00:00Z"));
        mockServer.verify();
    }

    @Test
    void listInstallationRepositoriesUsesInstallationTokenAndHandlesPagination() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add(HttpHeaders.LINK, "<https://api.github.com/installation/repositories?page=2>; rel=\"next\"");

        mockServer.expect(requestTo("https://api.github.com/installation/repositories?page=1&per_page=100"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer ghs_fake_install_token"))
                .andExpect(header(HttpHeaders.ACCEPT, "application/vnd.github+json"))
                .andExpect(header("X-GitHub-Api-Version", "2022-11-28"))
                .andRespond(withStatus(HttpStatus.OK).headers(headers).body("""
                        {
                          "total_count": 2,
                          "repositories": [
                            {
                              "id": 111,
                              "name": "core-api",
                              "full_name": "devpulse-org/core-api",
                              "html_url": "https://github.com/devpulse-org/core-api",
                              "default_branch": "main",
                              "private": true,
                              "owner": { "login": "devpulse-org" }
                            }
                          ]
                        }
                        """));

        // Requesting perPage=500 must be bounded to 100
        GitHubInstallationRepositoryPage page = apiClient.listInstallationRepositories("ghs_fake_install_token", 1, 500);
        assertThat(page.totalCount()).isEqualTo(2);
        assertThat(page.page()).isEqualTo(1);
        assertThat(page.perPage()).isEqualTo(100);
        assertThat(page.hasNext()).isTrue();
        assertThat(page.repositories()).hasSize(1);
        assertThat(page.repositories().get(0).id()).isEqualTo(111L);
        assertThat(page.repositories().get(0).ownerLogin()).isEqualTo("devpulse-org");
        assertThat(page.repositories().get(0).privateRepo()).isTrue();
        mockServer.verify();
    }

    @Test
    void mapsHttpErrorsRateLimitsTimeoutsAndMalformedResponsesSafely() {
        // 401 Unauthorized -> must not leak token
        mockServer.expect(requestTo("https://api.github.com/installation/repositories?page=1&per_page=10"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        assertThatThrownBy(() -> apiClient.listInstallationRepositories("secret-inst-token", 1, 10))
                .isInstanceOf(GitHubAppApiException.class)
                .satisfies(ex -> {
                    GitHubAppApiException apiEx = (GitHubAppApiException) ex;
                    assertThat(apiEx.getErrorType()).isEqualTo(ErrorType.UNAUTHORIZED);
                    assertThat(apiEx.getHttpStatus()).isEqualTo(401);
                    assertThat(apiEx.getMessage()).doesNotContain("secret-inst-token");
                });
        mockServer.reset();

        // 403 Forbidden (without rate-limit headers)
        mockServer.expect(requestTo("https://api.github.com/app/installations/1"))
                .andRespond(withStatus(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> apiClient.getInstallation(1L))
                .isInstanceOf(GitHubAppApiException.class)
                .satisfies(ex -> assertThat(((GitHubAppApiException) ex).getErrorType()).isEqualTo(ErrorType.FORBIDDEN));
        mockServer.reset();

        // 403 Rate Limit (X-RateLimit-Remaining: 0 without Retry-After)
        HttpHeaders exhaustedHeaders = new HttpHeaders();
        exhaustedHeaders.set("X-RateLimit-Remaining", "0");
        mockServer.expect(requestTo("https://api.github.com/app/installations/1"))
                .andRespond(withStatus(HttpStatus.FORBIDDEN).headers(exhaustedHeaders));
        assertThatThrownBy(() -> apiClient.getInstallation(1L))
                .isInstanceOf(GitHubAppApiException.class)
                .satisfies(ex -> {
                    GitHubAppApiException apiEx = (GitHubAppApiException) ex;
                    assertThat(apiEx.getErrorType()).isEqualTo(ErrorType.RATE_LIMITED);
                    assertThat(apiEx.getHttpStatus()).isEqualTo(403);
                    assertThat(apiEx.getRetryAfterSeconds()).isNull();
                });
        mockServer.reset();

        // 404 Not Found
        mockServer.expect(requestTo("https://api.github.com/app/installations/1"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> apiClient.getInstallation(1L))
                .isInstanceOf(GitHubAppApiException.class)
                .satisfies(ex -> assertThat(((GitHubAppApiException) ex).getErrorType()).isEqualTo(ErrorType.NOT_FOUND));
        mockServer.reset();

        // 422 Unprocessable Entity
        mockServer.expect(requestTo("https://api.github.com/app/installations/1/access_tokens"))
                .andRespond(withStatus(HttpStatus.UNPROCESSABLE_CONTENT));
        assertThatThrownBy(() -> apiClient.createInstallationAccessToken(1L))
                .isInstanceOf(GitHubAppApiException.class)
                .satisfies(ex -> assertThat(((GitHubAppApiException) ex).getErrorType()).isEqualTo(ErrorType.VALIDATION_ERROR));
        mockServer.reset();

        // 429 Rate Limit with Retry-After
        HttpHeaders rateHeaders = new HttpHeaders();
        rateHeaders.set(HttpHeaders.RETRY_AFTER, "42");
        mockServer.expect(requestTo("https://api.github.com/app/installations/1"))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).headers(rateHeaders));
        assertThatThrownBy(() -> apiClient.getInstallation(1L))
                .isInstanceOf(GitHubAppApiException.class)
                .satisfies(ex -> {
                    GitHubAppApiException apiEx = (GitHubAppApiException) ex;
                    assertThat(apiEx.getErrorType()).isEqualTo(ErrorType.RATE_LIMITED);
                    assertThat(apiEx.getRetryAfterSeconds()).isEqualTo(42L);
                });
        mockServer.reset();

        // 503 Upstream Error
        mockServer.expect(requestTo("https://api.github.com/app/installations/1"))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        assertThatThrownBy(() -> apiClient.getInstallation(1L))
                .isInstanceOf(GitHubAppApiException.class)
                .satisfies(ex -> assertThat(((GitHubAppApiException) ex).getErrorType()).isEqualTo(ErrorType.UPSTREAM_ERROR));
        mockServer.reset();

        // Timeout / ResourceAccessException
        mockServer.expect(requestTo("https://api.github.com/app/installations/1"))
                .andRespond(request -> {
                    throw new ResourceAccessException("Read timed out", new SocketTimeoutException("Read timed out"));
                });
        assertThatThrownBy(() -> apiClient.getInstallation(1L))
                .isInstanceOf(GitHubAppApiException.class)
                .satisfies(ex -> assertThat(((GitHubAppApiException) ex).getErrorType()).isEqualTo(ErrorType.NETWORK_OR_TIMEOUT));
        mockServer.reset();

        // Malformed JSON
        mockServer.expect(requestTo("https://api.github.com/app/installations/1"))
                .andRespond(withSuccess("{not-json", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> apiClient.getInstallation(1L))
                .isInstanceOf(GitHubAppApiException.class)
                .satisfies(ex -> assertThat(((GitHubAppApiException) ex).getErrorType()).isEqualTo(ErrorType.MALFORMED_RESPONSE));
    }
}
