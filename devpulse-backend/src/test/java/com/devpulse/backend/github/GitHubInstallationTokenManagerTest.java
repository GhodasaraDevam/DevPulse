package com.devpulse.backend.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.devpulse.backend.github.app.GitHubAppApiClient;
import com.devpulse.backend.github.app.GitHubInstallationToken;
import com.devpulse.backend.github.app.GitHubInstallationTokenManager;
import com.devpulse.backend.github.config.GitHubAppProperties;
import com.devpulse.backend.github.exception.GitHubAppApiException;
import com.devpulse.backend.github.exception.GitHubAppApiException.ErrorType;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class GitHubInstallationTokenManagerTest {

    private GitHubAppApiClient apiClient;
    private GitHubAppProperties properties;
    private MutableClock clock;
    private GitHubInstallationTokenManager manager;

    @BeforeEach
    void setUp() {
        apiClient = mock(GitHubAppApiClient.class);
        properties = new GitHubAppProperties();
        properties.setEnabled(true);
        properties.setTokenRefreshBufferSeconds(300L);
        clock = new MutableClock(Instant.parse("2026-12-12T12:00:00Z"));
        manager = new GitHubInstallationTokenManager(apiClient, properties, clock);
    }

    @Test
    void cachesTokenAndRefreshesInsideSafetyBufferAndOnExpiry() {
        Instant t0 = clock.instant();
        when(apiClient.createInstallationAccessToken(101L))
                .thenReturn(new GitHubInstallationToken("fake-token-1", t0.plusSeconds(3600)))
                .thenReturn(new GitHubInstallationToken("fake-token-2", t0.plusSeconds(7200)))
                .thenReturn(new GitHubInstallationToken("fake-token-3", t0.plusSeconds(10800)));

        // First call fetches token-1
        assertThat(manager.getInstallationToken(101L)).isEqualTo("fake-token-1");
        // Cache hit 10 minutes later
        clock.advanceSeconds(600);
        assertThat(manager.getInstallationToken(101L)).isEqualTo("fake-token-1");
        verify(apiClient, times(1)).createInstallationAccessToken(101L);

        // Inside 300s safety buffer (t0 + 3300s == expiresAt - 300s) -> refreshes to token-2
        clock.setInstant(t0.plusSeconds(3300));
        assertThat(manager.getInstallationToken(101L)).isEqualTo("fake-token-2");
        verify(apiClient, times(2)).createInstallationAccessToken(101L);

        // Past expiry -> refreshes to token-3
        clock.setInstant(t0.plusSeconds(7300));
        assertThat(manager.getInstallationToken(101L)).isEqualTo("fake-token-3");
        verify(apiClient, times(3)).createInstallationAccessToken(101L);
    }

    @Test
    void concurrentRequestsForSameInstallationIssueSingleTokenCreationRequest() throws Exception {
        CountDownLatch ready = new CountDownLatch(4);
        CountDownLatch start = new CountDownLatch(1);
        when(apiClient.createInstallationAccessToken(202L))
                .thenAnswer(inv -> {
                    Thread.sleep(50);
                    return new GitHubInstallationToken("fake-concurrent-token", clock.instant().plusSeconds(3600));
                });

        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<String>> futures = List.of(
                    pool.submit(() -> { ready.countDown(); start.await(5, TimeUnit.SECONDS); return manager.getInstallationToken(202L); }),
                    pool.submit(() -> { ready.countDown(); start.await(5, TimeUnit.SECONDS); return manager.getInstallationToken(202L); }),
                    pool.submit(() -> { ready.countDown(); start.await(5, TimeUnit.SECONDS); return manager.getInstallationToken(202L); }),
                    pool.submit(() -> { ready.countDown(); start.await(5, TimeUnit.SECONDS); return manager.getInstallationToken(202L); })
            );
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            for (Future<String> f : futures) {
                assertThat(f.get(5, TimeUnit.SECONDS)).isEqualTo("fake-concurrent-token");
            }
            verify(apiClient, times(1)).createInstallationAccessToken(202L);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void differentInstallationsUseIndependentCachesAndDoNotBlockEachOther() throws Exception {
        CountDownLatch inst1Entered = new CountDownLatch(1);
        CountDownLatch releaseInst1 = new CountDownLatch(1);

        when(apiClient.createInstallationAccessToken(1L)).thenAnswer(inv -> {
            inst1Entered.countDown();
            assertThat(releaseInst1.await(5, TimeUnit.SECONDS)).isTrue();
            return new GitHubInstallationToken("fake-token-inst1", clock.instant().plusSeconds(3600));
        });
        when(apiClient.createInstallationAccessToken(2L))
                .thenReturn(new GitHubInstallationToken("fake-token-inst2", clock.instant().plusSeconds(3600)));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<String> f1 = pool.submit(() -> manager.getInstallationToken(1L));
            assertThat(inst1Entered.await(5, TimeUnit.SECONDS)).isTrue();

            // Installation 2 must complete without waiting for installation 1
            Future<String> f2 = pool.submit(() -> manager.getInstallationToken(2L));
            assertThat(f2.get(2, TimeUnit.SECONDS)).isEqualTo("fake-token-inst2");

            releaseInst1.countDown();
            assertThat(f1.get(5, TimeUnit.SECONDS)).isEqualTo("fake-token-inst1");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void invalidatesCachedTokenOnAuthorizationFailureAndRedactsToString() {
        GitHubInstallationToken t1 = new GitHubInstallationToken("secret-fake-tok-1", clock.instant().plusSeconds(3600));
        GitHubInstallationToken t2 = new GitHubInstallationToken("secret-fake-tok-2", clock.instant().plusSeconds(3600));
        assertThat(t1.toString()).doesNotContain("secret-fake-tok-1").contains("[REDACTED]");

        when(apiClient.createInstallationAccessToken(303L)).thenReturn(t1, t2);

        assertThatThrownBy(() -> manager.executeWithInstallationToken(303L, token -> {
            assertThat(token).isEqualTo("secret-fake-tok-1");
            throw new GitHubAppApiException(ErrorType.UNAUTHORIZED, 401, "Bad credentials");
        })).isInstanceOf(GitHubAppApiException.class);

        // Next call must fetch t2 because t1 was invalidated
        assertThat(manager.getInstallationToken(303L)).isEqualTo("secret-fake-tok-2");
        verify(apiClient, times(2)).createInstallationAccessToken(303L);

        // Stale invalidation of t1 must not evict t2
        manager.invalidateIfMatches(303L, "secret-fake-tok-1");
        assertThat(manager.getInstallationToken(303L)).isEqualTo("secret-fake-tok-2");
        verify(apiClient, times(2)).createInstallationAccessToken(303L);
    }

    @Test
    void tokenWithLifetimeShorterThanRefreshBufferRefreshesOnSubsequentCalls() {
        Instant t0 = clock.instant();
        // Lifetime = 120s, safety buffer = 300s -> always inside refresh window
        when(apiClient.createInstallationAccessToken(404L))
                .thenReturn(new GitHubInstallationToken("short-tok-1", t0.plusSeconds(120)))
                .thenReturn(new GitHubInstallationToken("short-tok-2", t0.plusSeconds(120)));

        assertThat(manager.getInstallationToken(404L)).isEqualTo("short-tok-1");
        assertThat(manager.getInstallationToken(404L)).isEqualTo("short-tok-2");
        verify(apiClient, times(2)).createInstallationAccessToken(404L);
    }

    @Test
    void tokenCreationFailureWithWaitingCallersDoesNotCacheOrDeadlock() throws Exception {
        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        AtomicInteger attempts = new AtomicInteger();

        when(apiClient.createInstallationAccessToken(505L)).thenAnswer(inv -> {
            if (attempts.incrementAndGet() == 1) {
                firstEntered.countDown();
                assertThat(releaseFirst.await(5, TimeUnit.SECONDS)).isTrue();
                throw new GitHubAppApiException(ErrorType.UPSTREAM_ERROR, 503, "GitHub unavailable");
            }
            return new GitHubInstallationToken("recovered-tok", clock.instant().plusSeconds(3600));
        });

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<String> f1 = pool.submit(() -> manager.getInstallationToken(505L));
            assertThat(firstEntered.await(5, TimeUnit.SECONDS)).isTrue();

            Future<String> f2 = pool.submit(() -> manager.getInstallationToken(505L));
            releaseFirst.countDown();

            assertThatThrownBy(() -> f1.get(5, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(GitHubAppApiException.class);
            assertThat(f2.get(5, TimeUnit.SECONDS)).isEqualTo("recovered-tok");
            verify(apiClient, times(2)).createInstallationAccessToken(505L);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentUnauthorizedInvalidationsDoNotRemoveNewerToken() throws Exception {
        Instant exp = clock.instant().plusSeconds(3600);
        when(apiClient.createInstallationAccessToken(606L))
                .thenReturn(new GitHubInstallationToken("old-tok", exp))
                .thenReturn(new GitHubInstallationToken("new-tok", exp));

        CountDownLatch bothLoadedOldToken = new CountDownLatch(2);
        CountDownLatch proceedToFail = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> f1 = pool.submit(() -> {
                assertThatThrownBy(() -> manager.executeWithInstallationToken(606L, tok -> {
                    bothLoadedOldToken.countDown();
                    try {
                        assertThat(proceedToFail.await(5, TimeUnit.SECONDS)).isTrue();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    throw new GitHubAppApiException(ErrorType.UNAUTHORIZED, 401, "Unauthorized");
                })).isInstanceOf(GitHubAppApiException.class);
            });
            Future<?> f2 = pool.submit(() -> {
                assertThatThrownBy(() -> manager.executeWithInstallationToken(606L, tok -> {
                    bothLoadedOldToken.countDown();
                    try {
                        assertThat(proceedToFail.await(5, TimeUnit.SECONDS)).isTrue();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    throw new GitHubAppApiException(ErrorType.UNAUTHORIZED, 401, "Unauthorized");
                })).isInstanceOf(GitHubAppApiException.class);
            });

            assertThat(bothLoadedOldToken.await(5, TimeUnit.SECONDS)).isTrue();
            // Simulate a concurrent refresh caching new-tok before the 401s finish invalidating
            manager.invalidateIfMatches(606L, "old-tok");
            assertThat(manager.getInstallationToken(606L)).isEqualTo("new-tok");

            proceedToFail.countDown();
            f1.get(5, TimeUnit.SECONDS);
            f2.get(5, TimeUnit.SECONDS);

            // new-tok must still be cached and not evicted by the two late 401s for old-tok
            assertThat(manager.getInstallationToken(606L)).isEqualTo("new-tok");
            verify(apiClient, times(2)).createInstallationAccessToken(606L);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void enforcesHardCacheCapacityOf1000EntriesByEvictingEarliestExpiring() throws Exception {
        Instant base = clock.instant();
        when(apiClient.createInstallationAccessToken(anyLong())).thenAnswer(inv -> {
            long id = inv.getArgument(0);
            return new GitHubInstallationToken("tok-" + id, base.plusSeconds(1000 + id));
        });

        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<String>> futures = new java.util.ArrayList<>();
            for (long id = 1; id <= 1200; id++) {
                final long installId = id;
                futures.add(pool.submit(() -> manager.getInstallationToken(installId)));
            }
            for (Future<String> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        Map<Long, GitHubInstallationToken> cache =
                (Map<Long, GitHubInstallationToken>) ReflectionTestUtils.getField(manager, "tokenCache");
        assertThat(cache).isNotNull();
        assertThat(cache.size()).isLessThanOrEqualTo(1000);
    }

    @Test
    void usesFixed256LockStripesInsteadOfGrowingPerInstallationMap() {
        Object[] stripes = (Object[]) ReflectionTestUtils.getField(manager, "lockStripes");
        assertThat(stripes).isNotNull().hasSize(256);
        for (Object stripe : stripes) {
            assertThat(stripe).isNotNull();
        }

        when(apiClient.createInstallationAccessToken(anyLong())).thenAnswer(inv -> {
            long id = inv.getArgument(0);
            return new GitHubInstallationToken("tok-" + id, clock.instant().plusSeconds(3600));
        });
        for (long id = 1; id <= 300; id++) {
            manager.getInstallationToken(id);
        }

        Object[] stripesAfter = (Object[]) ReflectionTestUtils.getField(manager, "lockStripes");
        assertThat(stripesAfter).isSameAs(stripes).hasSize(256);
    }

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> current;

        MutableClock(Instant initial) {
            this.current = new AtomicReference<>(initial);
        }

        void setInstant(Instant instant) {
            current.set(instant);
        }

        void advanceSeconds(long seconds) {
            current.updateAndGet(i -> i.plusSeconds(seconds));
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }
}
