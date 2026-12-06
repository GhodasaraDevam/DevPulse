package com.devpulse.backend.auth.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.util.List;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Validates Origin and Referer headers on cookie-authenticated refresh and logout POST endpoints
 * to mitigate cross-site request forgery alongside SameSite cookie attributes.
 */
public class CookieCsrfOriginFilter extends OncePerRequestFilter {

    private static final List<String> PROTECTED_PATHS = List.of(
            "/api/v1/auth/refresh",
            "/api/v1/auth/logout"
    );

    private final AuthProperties authProperties;

    public CookieCsrfOriginFilter(AuthProperties authProperties) {
        this.authProperties = authProperties;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!HttpMethod.POST.matches(request.getMethod())) {
            return true;
        }
        return !PROTECTED_PATHS.contains(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String origin = request.getHeader("Origin");
        String referer = request.getHeader("Referer");

        boolean hasOrigin = origin != null && !origin.isBlank();
        boolean hasReferer = referer != null && !referer.isBlank();

        if (!hasOrigin && !hasReferer) {
            rejectForbidden(response);
            return;
        }

        if (hasOrigin && !isAllowedOrigin(origin.trim())) {
            rejectForbidden(response);
            return;
        }

        if (hasReferer) {
            String refererOrigin = extractOrigin(referer.trim());
            if (refererOrigin == null || !isAllowedOrigin(refererOrigin)) {
                rejectForbidden(response);
                return;
            }
        }

        filterChain.doFilter(request, response);
    }

    private void rejectForbidden(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write("{\"error\":\"forbidden\",\"message\":\"Invalid request origin\"}");
    }

    private boolean isAllowedOrigin(String candidateOrigin) {
        if (candidateOrigin == null || candidateOrigin.isBlank() || "*".equals(candidateOrigin)) {
            return false;
        }
        String normalizedCandidate = normalizeOrigin(candidateOrigin);
        if (normalizedCandidate == null) {
            return false;
        }
        List<String> allowedOrigins = authProperties.getCors().getAllowedOrigins();
        if (allowedOrigins == null) {
            return false;
        }
        return allowedOrigins.stream()
                .filter(allowed -> allowed != null && !"*".equals(allowed.trim()))
                .map(this::normalizeOrigin)
                .anyMatch(normalized -> normalized != null && normalized.equalsIgnoreCase(normalizedCandidate));
    }

    private String extractOrigin(String referer) {
        return normalizeOrigin(referer);
    }

    private String normalizeOrigin(String value) {
        try {
            URI uri = URI.create(value);
            if (uri.getScheme() == null || uri.getHost() == null) {
                return null;
            }
            int port = uri.getPort();
            return port == -1
                    ? uri.getScheme() + "://" + uri.getHost()
                    : uri.getScheme() + "://" + uri.getHost() + ":" + port;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
