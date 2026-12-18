package com.devpulse.backend.auth.security;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Shared PostgreSQL-backed fixed-window rate limiter using atomic INSERT ... ON CONFLICT DO UPDATE.
 * Coordinates across multiple backend replicas without requiring Redis.
 */
@Service
public class PostgresRateLimiterService {

    private static final Logger log = LoggerFactory.getLogger(PostgresRateLimiterService.class);

    public record RateLimitDecision(
            boolean allowed,
            int limit,
            long remaining,
            long retryAfterSeconds
    ) {
    }

    private final JdbcTemplate jdbcTemplate;
    private final RateLimitProperties properties;

    public PostgresRateLimiterService(JdbcTemplate jdbcTemplate, RateLimitProperties properties) {
        this.jdbcTemplate = jdbcTemplate;
        this.properties = properties;
    }

    public RateLimitDecision checkAndIncrement(String bucketKey, int maxRequests, long windowSeconds) {
        return checkAndIncrement(bucketKey, maxRequests, windowSeconds, Instant.now());
    }

    public RateLimitDecision checkAndIncrement(
            String bucketKey,
            int maxRequests,
            long windowSeconds,
            Instant now
    ) {
        long epochSec = now.getEpochSecond();
        long windowEpoch = (epochSec / windowSeconds) * windowSeconds;
        Instant windowStart = Instant.ofEpochSecond(windowEpoch);
        long retryAfter = Math.max(1L, (windowEpoch + windowSeconds) - epochSec);

        Integer count = jdbcTemplate.queryForObject(
                """
                INSERT INTO rate_limit_buckets (bucket_key, window_start, request_count)
                VALUES (?, ?, 1)
                ON CONFLICT (bucket_key, window_start)
                DO UPDATE SET request_count = rate_limit_buckets.request_count + 1
                RETURNING request_count
                """,
                Integer.class,
                bucketKey,
                Timestamp.from(windowStart)
        );
        int currentCount = count != null ? count : 1;
        boolean allowed = currentCount <= maxRequests;
        long remaining = Math.max(0L, (long) maxRequests - currentCount);
        return new RateLimitDecision(allowed, maxRequests, remaining, retryAfter);
    }

    @Scheduled(fixedDelayString = "${app.rate-limit.cleanup-interval-ms:300000}")
    public void scheduledCleanup() {
        if (!properties.isEnabled()) {
            return;
        }
        purgeExpiredBuckets(Instant.now());
    }

    public int purgeExpiredBuckets(Instant now) {
        Instant cutoff = now.minus(properties.getRetentionMinutes(), ChronoUnit.MINUTES);
        try {
            int deleted = jdbcTemplate.update(
                    "DELETE FROM rate_limit_buckets WHERE window_start < ?",
                    Timestamp.from(cutoff)
            );
            if (deleted > 0) {
                log.debug("Purged {} expired rate_limit_buckets row(s)", deleted);
            }
            return deleted;
        } catch (DataAccessException ex) {
            log.warn("Rate-limit bucket cleanup skipped: {}", ex.getMessage());
            return 0;
        }
    }
}
