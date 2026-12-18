package com.devpulse.backend.github.config;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Externalized configuration properties for GitHub App authorization and API integration.
 * Required App credentials are validated only when {@code enabled} is {@code true}.
 */
@Validated
@ConfigurationProperties(prefix = "app.github.app")
public class GitHubAppProperties {

    private boolean enabled = false;

    private Long appId;

    private String appSlug;

    private String privateKeyPem;

    @NotBlank(message = "GitHub API base URL must not be blank")
    private String apiBaseUrl = "https://api.github.com";

    @NotBlank(message = "GitHub API version must not be blank")
    private String apiVersion = "2022-11-28";

    @Min(100)
    private int connectTimeoutMs = 5000;

    @Min(100)
    private int readTimeoutMs = 10000;

    @Min(0)
    private long tokenRefreshBufferSeconds = 300;

    private boolean manualConnectionEnabled = true;

    @AssertTrue(message = "app.github.app.app-id must be positive when GitHub App is enabled")
    public boolean isAppIdValidWhenEnabled() {
        return !enabled || (appId != null && appId > 0);
    }

    @AssertTrue(message = "app.github.app.app-slug must be configured when GitHub App is enabled")
    public boolean isAppSlugValidWhenEnabled() {
        return !enabled || (appSlug != null && !appSlug.trim().isEmpty());
    }

    @AssertTrue(message = "app.github.app.private-key-pem must be configured when GitHub App is enabled")
    public boolean isPrivateKeyPemValidWhenEnabled() {
        return !enabled || (privateKeyPem != null && !privateKeyPem.trim().isEmpty());
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Long getAppId() {
        return appId;
    }

    public void setAppId(Long appId) {
        this.appId = appId;
    }

    public String getAppSlug() {
        return appSlug;
    }

    public void setAppSlug(String appSlug) {
        this.appSlug = appSlug;
    }

    public String getPrivateKeyPem() {
        return privateKeyPem;
    }

    public void setPrivateKeyPem(String privateKeyPem) {
        this.privateKeyPem = privateKeyPem;
    }

    public String getApiBaseUrl() {
        return apiBaseUrl;
    }

    public void setApiBaseUrl(String apiBaseUrl) {
        this.apiBaseUrl = apiBaseUrl;
    }

    public String getApiVersion() {
        return apiVersion;
    }

    public void setApiVersion(String apiVersion) {
        this.apiVersion = apiVersion;
    }

    public int getConnectTimeoutMs() {
        return connectTimeoutMs;
    }

    public void setConnectTimeoutMs(int connectTimeoutMs) {
        this.connectTimeoutMs = connectTimeoutMs;
    }

    public int getReadTimeoutMs() {
        return readTimeoutMs;
    }

    public void setReadTimeoutMs(int readTimeoutMs) {
        this.readTimeoutMs = readTimeoutMs;
    }

    public long getTokenRefreshBufferSeconds() {
        return tokenRefreshBufferSeconds;
    }

    public void setTokenRefreshBufferSeconds(long tokenRefreshBufferSeconds) {
        this.tokenRefreshBufferSeconds = tokenRefreshBufferSeconds;
    }

    public boolean isManualConnectionEnabled() {
        return manualConnectionEnabled;
    }

    public void setManualConnectionEnabled(boolean manualConnectionEnabled) {
        this.manualConnectionEnabled = manualConnectionEnabled;
    }
}
