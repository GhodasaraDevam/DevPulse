package com.devpulse.backend.github;

import static org.assertj.core.api.Assertions.assertThat;

import com.devpulse.backend.github.config.GitHubAppProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;
import org.springframework.context.annotation.Configuration;

class GitHubAppPropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ValidationAutoConfiguration.class))
            .withUserConfiguration(TestConfig.class);

    @Configuration
    @EnableConfigurationProperties(GitHubAppProperties.class)
    static class TestConfig {
    }

    @Test
    void bindsDefaultsAndStartsWhenGitHubAppIsDisabledWithoutCredentials() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            GitHubAppProperties props = context.getBean(GitHubAppProperties.class);
            assertThat(props.isEnabled()).isFalse();
            assertThat(props.isManualConnectionEnabled()).isTrue();
            assertThat(props.getApiBaseUrl()).isEqualTo("https://api.github.com");
            assertThat(props.getApiVersion()).isEqualTo("2022-11-28");
            assertThat(props.getConnectTimeoutMs()).isEqualTo(5000);
            assertThat(props.getReadTimeoutMs()).isEqualTo(10000);
            assertThat(props.getAppId()).isNull();
            assertThat(props.getAppSlug()).isNull();
            assertThat(props.getPrivateKeyPem()).isNull();
        });
    }

    @Test
    void failsValidationWhenEnabledWithoutRequiredCredentials() {
        contextRunner
                .withPropertyValues("app.github.app.enabled=true")
                .run(context -> assertThat(context).hasFailed());

        contextRunner
                .withPropertyValues(
                        "app.github.app.enabled=true",
                        "app.github.app.app-id=12345",
                        "app.github.app.app-slug=devpulse-test"
                )
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void bindsAllPropertiesWhenEnabledWithSyntheticValues() {
        contextRunner
                .withPropertyValues(
                        "app.github.app.enabled=true",
                        "app.github.app.app-id=987654",
                        "app.github.app.app-slug=devpulse-app",
                        "app.github.app.private-key-pem=SYNTHETIC-TEST-PEM-PLACEHOLDER",
                        "app.github.app.api-base-url=https://github.example.com/api/v3",
                        "app.github.app.api-version=2022-11-28",
                        "app.github.app.connect-timeout-ms=3000",
                        "app.github.app.read-timeout-ms=8000",
                        "app.github.app.manual-connection-enabled=false"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    GitHubAppProperties props = context.getBean(GitHubAppProperties.class);
                    assertThat(props.isEnabled()).isTrue();
                    assertThat(props.getAppId()).isEqualTo(987654L);
                    assertThat(props.getAppSlug()).isEqualTo("devpulse-app");
                    assertThat(props.getPrivateKeyPem()).isEqualTo("SYNTHETIC-TEST-PEM-PLACEHOLDER");
                    assertThat(props.getApiBaseUrl()).isEqualTo("https://github.example.com/api/v3");
                    assertThat(props.getConnectTimeoutMs()).isEqualTo(3000);
                    assertThat(props.getReadTimeoutMs()).isEqualTo(8000);
                    assertThat(props.isManualConnectionEnabled()).isFalse();
                });
    }
}
