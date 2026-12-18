package com.devpulse.backend.github.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Enables GitHub integration configuration and fails fast when webhook secret is missing.
 */
@Configuration
@EnableConfigurationProperties({GitHubProperties.class, GitHubAppProperties.class})
public class GitHubConfig {

    public GitHubConfig(GitHubProperties properties) {
        if (properties.getWebhookSecret() == null || properties.getWebhookSecret().trim().isEmpty()) {
            throw new IllegalStateException("app.github.webhook-secret (GITHUB_WEBHOOK_SECRET) must be configured");
        }
    }
}
