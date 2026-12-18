package com.devpulse.backend.github.validation;

import java.net.URI;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Validates GitHub repository and webhook-derived reference URLs without trusting external hosts or schemes.
 */
public final class GitHubUrlValidator {

    public static final String REPOSITORY_URL_REGEX =
            "^https://github\\.com/[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+/?$";

    private static final Pattern REPOSITORY_URL_PATTERN =
            Pattern.compile("^https://github\\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)/?$");

    private static final Pattern WEBHOOK_PATH_PATTERN =
            Pattern.compile("^/[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+(?:/[A-Za-z0-9_./-]+)?$");

    private static final int MAX_URL_LENGTH = 1000;

    private GitHubUrlValidator() {
    }

    public record ParsedRepositoryUrl(String owner, String repository) {
    }

    /**
     * Parses a canonical {@code https://github.com/<owner>/<repo>} URL (with optional trailing slash).
     */
    public static Optional<ParsedRepositoryUrl> parseRepositoryUrl(String rawUrl) {
        if (rawUrl == null) {
            return Optional.empty();
        }
        String trimmed = rawUrl.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_URL_LENGTH) {
            return Optional.empty();
        }
        Matcher matcher = REPOSITORY_URL_PATTERN.matcher(trimmed);
        if (!matcher.matches()) {
            return Optional.empty();
        }
        return Optional.of(new ParsedRepositoryUrl(matcher.group(1), matcher.group(2)));
    }

    /**
     * Verifies that {@code htmlUrl} is a valid HTTPS GitHub repository URL whose owner and repository
     * segments match {@code ownerLogin} and {@code repositoryName} (case-insensitively per GitHub rules).
     */
    public static boolean isRepositoryUrlConsistent(
            String htmlUrl,
            String ownerLogin,
            String repositoryName
    ) {
        if (ownerLogin == null || ownerLogin.isBlank() || repositoryName == null || repositoryName.isBlank()) {
            return false;
        }
        Optional<ParsedRepositoryUrl> parsed = parseRepositoryUrl(htmlUrl);
        if (parsed.isEmpty()) {
            return false;
        }
        return parsed.get().owner().equalsIgnoreCase(ownerLogin.trim())
                && parsed.get().repository().equalsIgnoreCase(repositoryName.trim());
    }

    /**
     * Validates webhook-derived commit and pull-request URLs, allowing only HTTPS URLs on {@code github.com}.
     * Rejects {@code http:}, {@code javascript:}, {@code data:}, arbitrary hosts, userinfo, ports, and malformed URLs.
     */
    public static boolean isValidWebhookReferenceUrl(String rawUrl) {
        if (rawUrl == null) {
            return false;
        }
        String trimmed = rawUrl.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_URL_LENGTH || containsControlChars(trimmed)) {
            return false;
        }

        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException ex) {
            return false;
        }

        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            return false;
        }
        if (!"github.com".equalsIgnoreCase(uri.getHost())) {
            return false;
        }
        if (uri.getPort() != -1 || uri.getRawUserInfo() != null) {
            return false;
        }

        String path = uri.getRawPath();
        if (path == null || path.contains("..") || !WEBHOOK_PATH_PATTERN.matcher(path).matches()) {
            return false;
        }

        return true;
    }

    /**
     * Normalizes untrusted plain-text metadata (titles, author logins) by collapsing control characters.
     */
    public static String sanitizePlainText(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.replaceAll("[\\p{Cntrl}]+", " ").trim();
        return normalized.isEmpty() ? null : normalized;
    }

    private static boolean containsControlChars(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (Character.isISOControl(value.charAt(i))) {
                return true;
            }
        }
        return false;
    }
}
