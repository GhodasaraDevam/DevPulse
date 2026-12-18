package com.devpulse.backend.auth.security;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Enforces PostgreSQL-backed rate limits using bounded route-group keys on public authentication
 * endpoints and a pre-verification flood guard on GitHub webhook ingestion.
 *
 * <p>Legitimate GitHub webhook deliveries are metered separately in {@code GitHubWebhookController}
 * after HMAC-SHA256 signature verification so unsigned floods cannot exhaust verified quota.
 */
public class RateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);
    private static final String AUTH_PREFIX = "/api/v1/auth/";
    private static final String WEBHOOK_PATH = "/api/v1/webhooks/github";

    private final PostgresRateLimiterService rateLimiterService;
    private final RateLimitProperties properties;
    private final Counter authRejectedCounter;
    private final Counter webhookPreVerifyRejectedCounter;

    public RateLimitFilter(
            PostgresRateLimiterService rateLimiterService,
            RateLimitProperties properties,
            MeterRegistry meterRegistry
    ) {
        this.rateLimiterService = rateLimiterService;
        this.properties = properties;
        this.authRejectedCounter = Counter.builder("devpulse.rate_limit.rejected")
                .description("Number of requests rejected by rate limiting")
                .tag("scope", "auth")
                .register(meterRegistry);
        this.webhookPreVerifyRejectedCounter = Counter.builder("devpulse.rate_limit.rejected")
                .description("Number of requests rejected by pre-verification webhook rate limiting")
                .tag("scope", "webhook_pre_verify")
                .register(meterRegistry);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!properties.isEnabled()) {
            return true;
        }
        if (!HttpMethod.POST.matches(request.getMethod())) {
            return true;
        }
        String uri = request.getRequestURI();
        return !uri.startsWith(AUTH_PREFIX) && !WEBHOOK_PATH.equals(uri);
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String uri = request.getRequestURI();
        String clientIp = sanitizeIp(request.getRemoteAddr());
        boolean isWebhook = WEBHOOK_PATH.equals(uri);

        String routeGroup = isWebhook ? "webhook:github:pre" : resolveAuthRouteGroup(uri);
        String scope = isWebhook ? "webhook_pre_verify" : "auth";
        String bucketKey = routeGroup + ":" + clientIp;
        int limit = isWebhook ? properties.getWebhookPreVerifyMaxRequests() : properties.getAuthMaxRequests();
        long windowSec = isWebhook ? properties.getWebhookWindowSeconds() : properties.getAuthWindowSeconds();

        PostgresRateLimiterService.RateLimitDecision decision =
                rateLimiterService.checkAndIncrement(bucketKey, limit, windowSec);

        response.setHeader("X-RateLimit-Limit", String.valueOf(decision.limit()));
        response.setHeader("X-RateLimit-Remaining", String.valueOf(decision.remaining()));

        if (!decision.allowed()) {
            if (isWebhook) {
                webhookPreVerifyRejectedCounter.increment();
            } else {
                authRejectedCounter.increment();
            }
            log.warn("Rate limit exceeded: scope={} group={} retryAfter={}s", scope, routeGroup, decision.retryAfterSeconds());
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setHeader("Retry-After", String.valueOf(decision.retryAfterSeconds()));
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write(
                    "{\"error\":\"rate_limited\",\"message\":\"Too many requests; please retry later\"}"
            );
            return;
        }

        filterChain.doFilter(request, response);
    }

    public static String resolveAuthRouteGroup(String uri) {
        if ("/api/v1/auth/login".equals(uri)) {
            return "auth:login";
        }
        if ("/api/v1/auth/register".equals(uri)) {
            return "auth:register";
        }
        if ("/api/v1/auth/refresh".equals(uri)) {
            return "auth:refresh";
        }
        if ("/api/v1/auth/logout".equals(uri)) {
            return "auth:logout";
        }
        return "auth:other";
    }

    public static String sanitizeIp(String rawIp) {
        if (rawIp == null || rawIp.isBlank()) {
            return "unknown";
        }
        String cleaned = rawIp.trim();
        return cleaned.length() > 64 ? cleaned.substring(0, 64) : cleaned;
    }
}
