package com.devpulse.backend.github.app;

import com.devpulse.backend.github.config.GitHubAppProperties;
import com.devpulse.backend.github.exception.GitHubAppApiException;
import com.devpulse.backend.github.exception.GitHubAppApiException.ErrorType;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Thread-safe, bounded in-memory cache and refresh coordinator for GitHub App installation access tokens.
 * Tokens are never persisted to PostgreSQL or exposed in logs/DTOs.
 *
 * <p>Uses a fixed-size striped lock array ({@value #LOCK_STRIPE_COUNT} stripes) to deduplicate
 * concurrent refreshes per installation without unbounded lock-map growth, and enforces a hard
 * {@value #MAX_CACHED_ENTRIES}-entry cache capacity. Eviction may trigger an additional token
 * refresh for a subsequent request, but does not invalidate tokens already held by in-flight
 * operations.
 */
@Component
public class GitHubInstallationTokenManager {

    static final int MAX_CACHED_ENTRIES = 1000;
    static final int LOCK_STRIPE_COUNT = 256;

    private final GitHubAppApiClient apiClient;
    private final GitHubAppProperties properties;
    private final Clock clock;
    private final ConcurrentHashMap<Long, GitHubInstallationToken> tokenCache = new ConcurrentHashMap<>();
    private final Object[] lockStripes = new Object[LOCK_STRIPE_COUNT];
    private final Object cacheMutationLock = new Object();

    @Autowired
    public GitHubInstallationTokenManager(
            GitHubAppApiClient apiClient,
            GitHubAppProperties properties
    ) {
        this(apiClient, properties, Clock.systemUTC());
    }

    public GitHubInstallationTokenManager(
            GitHubAppApiClient apiClient,
            GitHubAppProperties properties,
            Clock clock
    ) {
        this.apiClient = apiClient;
        this.properties = properties;
        this.clock = clock;
        for (int i = 0; i < LOCK_STRIPE_COUNT; i++) {
            this.lockStripes[i] = new Object();
        }
    }

    /**
     * Returns a valid installation access token from the in-memory cache, refreshing it under a
     * striped installation lock if missing or within the configured safety buffer before expiration.
     */
    public String getInstallationToken(long installationId) {
        GitHubInstallationToken cached = tokenCache.get(installationId);
        if (isUsable(cached)) {
            return cached.token();
        }

        Object lock = stripeFor(installationId);
        synchronized (lock) {
            GitHubInstallationToken rechecked = tokenCache.get(installationId);
            if (isUsable(rechecked)) {
                return rechecked.token();
            }

            GitHubInstallationToken fresh = apiClient.createInstallationAccessToken(installationId);
            storeTokenWithinCapacity(installationId, fresh);
            return fresh.token();
        }
    }

    /**
     * Executes an installation-authenticated operation, invalidating the cached token if GitHub
     * responds with 401 Unauthorized. Does not automatically retry the operation.
     */
    public <T> T executeWithInstallationToken(long installationId, Function<String, T> operation) {
        String token = getInstallationToken(installationId);
        try {
            return operation.apply(token);
        } catch (GitHubAppApiException ex) {
            if (ex.getErrorType() == ErrorType.UNAUTHORIZED) {
                invalidateIfMatches(installationId, token);
            }
            throw ex;
        }
    }

    /**
     * Unconditionally removes any cached token for the given installation ID.
     */
    public void invalidateToken(long installationId) {
        tokenCache.remove(installationId);
    }

    /**
     * Removes the cached token only if it matches the token that failed authorization,
     * avoiding evicting a newer token refreshed concurrently by another thread.
     */
    public void invalidateIfMatches(long installationId, String failedToken) {
        if (failedToken == null) {
            return;
        }
        tokenCache.computeIfPresent(installationId, (id, current) ->
                failedToken.equals(current.token()) ? null : current
        );
    }

    private Object stripeFor(long installationId) {
        int index = Long.hashCode(installationId) & (LOCK_STRIPE_COUNT - 1);
        return lockStripes[index];
    }

    private void storeTokenWithinCapacity(long installationId, GitHubInstallationToken fresh) {
        synchronized (cacheMutationLock) {
            if (tokenCache.containsKey(installationId)) {
                tokenCache.put(installationId, fresh);
                return;
            }
            if (tokenCache.size() >= MAX_CACHED_ENTRIES) {
                Instant now = clock.instant();
                tokenCache.entrySet().removeIf(entry -> !entry.getValue().expiresAt().isAfter(now));
                while (tokenCache.size() >= MAX_CACHED_ENTRIES) {
                    evictEarliestExpiringEntry();
                }
            }
            tokenCache.put(installationId, fresh);
        }
    }

    private void evictEarliestExpiringEntry() {
        Map.Entry<Long, GitHubInstallationToken> earliest = tokenCache.entrySet().stream()
                .min(Comparator.comparing(e -> e.getValue().expiresAt()))
                .orElse(null);
        if (earliest != null) {
            tokenCache.remove(earliest.getKey(), earliest.getValue());
        }
    }

    private boolean isUsable(GitHubInstallationToken token) {
        if (token == null || token.token() == null || token.expiresAt() == null) {
            return false;
        }
        Instant refreshThreshold = token.expiresAt().minusSeconds(properties.getTokenRefreshBufferSeconds());
        return clock.instant().isBefore(refreshThreshold);
    }
}
