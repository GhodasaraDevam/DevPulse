package com.devpulse.backend.github.app;

import com.devpulse.backend.github.config.GitHubAppProperties;
import com.devpulse.backend.github.exception.GitHubAppApiException;
import com.devpulse.backend.github.exception.GitHubAppApiException.ErrorType;
import com.devpulse.backend.github.exception.GitHubAppConfigurationException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Outbound HTTP client for GitHub App and installation endpoints using Spring {@link RestClient}.
 * Never includes credentials, JWTs, or installation tokens in exceptions or logs.
 */
@Component
public class GitHubAppApiClient {

    private static final String GITHUB_ACCEPT_HEADER = "application/vnd.github+json";
    private static final String GITHUB_API_VERSION_HEADER = "X-GitHub-Api-Version";
    private static final int MAX_PER_PAGE = 100;

    private final RestClient restClient;
    private final GitHubAppProperties properties;
    private final GitHubAppJwtSigner jwtSigner;
    private final JsonMapper jsonMapper;

    @Autowired
    public GitHubAppApiClient(
            GitHubAppProperties properties,
            GitHubAppJwtSigner jwtSigner,
            JsonMapper jsonMapper
    ) {
        this(createDefaultRestClientBuilder(properties), properties, jwtSigner, jsonMapper);
    }

    public GitHubAppApiClient(
            RestClient.Builder restClientBuilder,
            GitHubAppProperties properties,
            GitHubAppJwtSigner jwtSigner,
            JsonMapper jsonMapper
    ) {
        this.properties = properties;
        this.jwtSigner = jwtSigner;
        this.jsonMapper = jsonMapper;
        this.restClient = restClientBuilder
                .baseUrl(normalizeBaseUrl(properties.getApiBaseUrl()))
                .defaultHeader(HttpHeaders.ACCEPT, GITHUB_ACCEPT_HEADER)
                .defaultHeader(GITHUB_API_VERSION_HEADER, properties.getApiVersion())
                .build();
    }

    private static RestClient.Builder createDefaultRestClientBuilder(GitHubAppProperties properties) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(properties.getConnectTimeoutMs());
        requestFactory.setReadTimeout(properties.getReadTimeoutMs());
        return RestClient.builder().requestFactory(requestFactory);
    }

    private static String normalizeBaseUrl(String baseUrl) {
        String trimmed = baseUrl != null ? baseUrl.trim() : "https://api.github.com";
        return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }

    /**
     * Retrieves installation metadata using App JWT authentication.
     */
    public GitHubAppInstallationInfo getInstallation(long installationId) {
        ensureEnabled();
        String appJwt = jwtSigner.generateAppJwt();
        ResponseEntity<String> response = execute(() -> restClient.get()
                .uri("/app/installations/{installationId}", installationId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + appJwt)
                .retrieve()
                .toEntity(String.class));

        Map<String, Object> body = parseJsonObject(response.getBody());
        long id = requirePositiveLong(body, "id");

        Map<String, Object> account = asObjectMap(body.get("account"));
        if (account == null) {
            throw new GitHubAppApiException(
                    ErrorType.MALFORMED_RESPONSE, 200, "GitHub installation response missing account"
            );
        }
        String accountLogin = requireNonBlankString(account, "login");
        String accountType = requireNonBlankString(account, "type");
        boolean suspended = body.get("suspended_at") != null;

        Map<String, String> permissions = new LinkedHashMap<>();
        Map<String, Object> rawPermissions = asObjectMap(body.get("permissions"));
        if (rawPermissions != null) {
            for (Map.Entry<String, Object> entry : rawPermissions.entrySet()) {
                if (entry.getValue() != null) {
                    permissions.put(entry.getKey(), entry.getValue().toString());
                }
            }
        }

        return new GitHubAppInstallationInfo(
                id,
                accountLogin,
                accountType,
                suspended,
                Collections.unmodifiableMap(permissions)
        );
    }

    /**
     * Creates a short-lived installation access token using App JWT authentication.
     * Non-idempotent; callers must not blindly retry on ambiguous failures.
     */
    public GitHubInstallationToken createInstallationAccessToken(long installationId) {
        ensureEnabled();
        String appJwt = jwtSigner.generateAppJwt();
        ResponseEntity<String> response = execute(() -> restClient.post()
                .uri("/app/installations/{installationId}/access_tokens", installationId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + appJwt)
                .retrieve()
                .toEntity(String.class));

        Map<String, Object> body = parseJsonObject(response.getBody());
        String token = requireNonBlankString(body, "token");
        String expiresAtRaw = requireNonBlankString(body, "expires_at");
        Instant expiresAt;
        try {
            expiresAt = Instant.parse(expiresAtRaw);
        } catch (Exception ex) {
            throw new GitHubAppApiException(
                    ErrorType.MALFORMED_RESPONSE, 200, null, "Invalid expires_at timestamp in token response", ex
            );
        }
        return new GitHubInstallationToken(token, expiresAt);
    }

    /**
     * Lists repositories accessible to an installation using installation access-token authentication.
     */
    public GitHubInstallationRepositoryPage listInstallationRepositories(
            String installationAccessToken,
            int page,
            int perPage
    ) {
        ensureEnabled();
        if (installationAccessToken == null || installationAccessToken.isBlank()) {
            throw new GitHubAppApiException(
                    ErrorType.UNAUTHORIZED, 401, "Installation access token is required"
            );
        }
        int safePage = Math.max(page, 1);
        int safePerPage = Math.min(Math.max(perPage, 1), MAX_PER_PAGE);

        ResponseEntity<String> response = execute(() -> restClient.get()
                .uri(uriBuilder -> uriBuilder
                        .path("/installation/repositories")
                        .queryParam("page", safePage)
                        .queryParam("per_page", safePerPage)
                        .build())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + installationAccessToken)
                .retrieve()
                .toEntity(String.class));

        Map<String, Object> body = parseJsonObject(response.getBody());
        int totalCount = requireNonNegativeInt(body, "total_count");
        Object reposRaw = body.get("repositories");
        if (!(reposRaw instanceof List<?> repoList)) {
            throw new GitHubAppApiException(
                    ErrorType.MALFORMED_RESPONSE, 200, "GitHub installation repositories response missing repositories list"
            );
        }

        List<GitHubInstallationRepositorySummary> summaries = new ArrayList<>(repoList.size());
        for (Object item : repoList) {
            Map<String, Object> repoMap = asObjectMap(item);
            if (repoMap == null) {
                throw new GitHubAppApiException(
                        ErrorType.MALFORMED_RESPONSE, 200, "Malformed repository entry in GitHub response"
                );
            }
            long repoId = requirePositiveLong(repoMap, "id");
            String name = requireNonBlankString(repoMap, "name");
            String fullName = requireNonBlankString(repoMap, "full_name");
            String htmlUrl = requireNonBlankString(repoMap, "html_url");
            Map<String, Object> ownerMap = asObjectMap(repoMap.get("owner"));
            if (ownerMap == null) {
                throw new GitHubAppApiException(
                        ErrorType.MALFORMED_RESPONSE, 200, "GitHub repository entry missing owner"
                );
            }
            String ownerLogin = requireNonBlankString(ownerMap, "login");
            Object defaultBranchRaw = repoMap.get("default_branch");
            String defaultBranch = defaultBranchRaw != null ? defaultBranchRaw.toString().trim() : null;
            if (defaultBranch != null && defaultBranch.isEmpty()) {
                defaultBranch = null;
            }
            boolean isPrivate = Boolean.TRUE.equals(repoMap.get("private"));
            summaries.add(new GitHubInstallationRepositorySummary(
                    repoId, ownerLogin, name, fullName, htmlUrl, defaultBranch, isPrivate
            ));
        }

        String linkHeader = response.getHeaders().getFirst(HttpHeaders.LINK);
        boolean hasNext = (linkHeader != null && linkHeader.contains("rel=\"next\""))
                || ((long) safePage * safePerPage < totalCount);

        return new GitHubInstallationRepositoryPage(
                totalCount,
                safePage,
                safePerPage,
                hasNext,
                Collections.unmodifiableList(summaries)
        );
    }

    private void ensureEnabled() {
        if (!properties.isEnabled()) {
            throw new GitHubAppConfigurationException("GitHub App integration is disabled");
        }
    }

    private <T> T execute(RestCall<T> call) {
        try {
            return call.run();
        } catch (RestClientResponseException ex) {
            throw mapHttpError(ex);
        } catch (ResourceAccessException ex) {
            throw new GitHubAppApiException(
                    ErrorType.NETWORK_OR_TIMEOUT,
                    0,
                    null,
                    "GitHub API request failed due to network or timeout",
                    ex
            );
        } catch (RestClientException ex) {
            throw new GitHubAppApiException(
                    ErrorType.MALFORMED_RESPONSE,
                    0,
                    null,
                    "Unexpected GitHub API client failure",
                    ex
            );
        }
    }

    private GitHubAppApiException mapHttpError(RestClientResponseException ex) {
        int status = ex.getStatusCode().value();
        HttpHeaders headers = ex.getResponseHeaders();
        Long retryAfter = parseRetryAfterSeconds(headers);
        boolean rateLimitExhausted = headers != null && "0".equals(headers.getFirst("X-RateLimit-Remaining"));

        return switch (status) {
            case 401 -> new GitHubAppApiException(
                    ErrorType.UNAUTHORIZED, status, retryAfter, "GitHub API authentication failed (401)"
            );
            case 403 -> rateLimitExhausted || retryAfter != null
                    ? new GitHubAppApiException(
                            ErrorType.RATE_LIMITED, status, retryAfter, "GitHub API rate limit exceeded (403)"
                    )
                    : new GitHubAppApiException(
                            ErrorType.FORBIDDEN, status, null, "GitHub API access forbidden or insufficient permissions (403)"
                    );
            case 404 -> new GitHubAppApiException(
                    ErrorType.NOT_FOUND, status, null, "GitHub installation or repository not found (404)"
            );
            case 422 -> new GitHubAppApiException(
                    ErrorType.VALIDATION_ERROR, status, null, "GitHub API rejected request parameters (422)"
            );
            case 429 -> new GitHubAppApiException(
                    ErrorType.RATE_LIMITED, status, retryAfter, "GitHub API rate limit exceeded (429)"
            );
            default -> status >= 500
                    ? new GitHubAppApiException(
                            ErrorType.UPSTREAM_ERROR, status, retryAfter, "GitHub API service error (" + status + ")"
                    )
                    : new GitHubAppApiException(
                            ErrorType.MALFORMED_RESPONSE, status, retryAfter, "Unexpected GitHub API status (" + status + ")"
                    );
        };
    }

    private Long parseRetryAfterSeconds(HttpHeaders headers) {
        if (headers == null) {
            return null;
        }
        String raw = headers.getFirst(HttpHeaders.RETRY_AFTER);
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            long parsed = Long.parseLong(raw.trim());
            return parsed >= 0 ? parsed : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private Map<String, Object> parseJsonObject(String rawBody) {
        if (rawBody == null || rawBody.isBlank()) {
            throw new GitHubAppApiException(
                    ErrorType.MALFORMED_RESPONSE, 200, "GitHub API returned an empty response body"
            );
        }
        try {
            Map<String, Object> parsed = jsonMapper.readValue(rawBody, new TypeReference<>() {});
            if (parsed == null) {
                throw new GitHubAppApiException(
                        ErrorType.MALFORMED_RESPONSE, 200, "GitHub API returned null JSON object"
                );
            }
            return parsed;
        } catch (GitHubAppApiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new GitHubAppApiException(
                    ErrorType.MALFORMED_RESPONSE, 200, null, "GitHub API returned malformed JSON", ex
            );
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> asObjectMap(Object value) {
        if (value instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        return null;
    }

    private long requirePositiveLong(Map<String, Object> map, String key) {
        Object val = map.get(key);
        if (val instanceof Number num && num.longValue() > 0) {
            return num.longValue();
        }
        throw new GitHubAppApiException(
                ErrorType.MALFORMED_RESPONSE, 200, "GitHub API response missing positive numeric field: " + key
        );
    }

    private int requireNonNegativeInt(Map<String, Object> map, String key) {
        Object val = map.get(key);
        if (val instanceof Number num && num.intValue() >= 0) {
            return num.intValue();
        }
        throw new GitHubAppApiException(
                ErrorType.MALFORMED_RESPONSE, 200, "GitHub API response missing non-negative integer field: " + key
        );
    }

    private String requireNonBlankString(Map<String, Object> map, String key) {
        Object val = map.get(key);
        if (val instanceof String str && !str.isBlank()) {
            return str.trim();
        }
        throw new GitHubAppApiException(
                ErrorType.MALFORMED_RESPONSE, 200, "GitHub API response missing string field: " + key
        );
    }

    @FunctionalInterface
    private interface RestCall<T> {
        T run();
    }
}
