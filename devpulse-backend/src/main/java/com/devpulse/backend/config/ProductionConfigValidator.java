package com.devpulse.backend.config;

import jakarta.annotation.PostConstruct;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Fails backend startup immediately when running outside dev/test profiles with missing,
 * placeholder, or development-fallback credentials and secrets.
 */
@Component
public class ProductionConfigValidator {

    private static final List<String> FORBIDDEN_MARKERS = List.of(
            "replace-with-",
            "replace_with_",
            "change-me",
            "devpulse-local-dev-",
            "devpulse_dev_password",
            "devpulse_rabbit_password",
            "devpulse_minio_password"
    );

    private final Environment environment;

    public ProductionConfigValidator(Environment environment) {
        this.environment = environment;
    }

    @PostConstruct
    public void validate() {
        if (environment.acceptsProfiles(Profiles.of("dev", "test"))) {
            return;
        }
        validateProperties(environment);
    }

    public static void validateProperties(Environment env) {
        List<String> errors = new ArrayList<>();

        checkRequired(env, "spring.datasource.url", "SPRING_DATASOURCE_URL", errors);
        checkRequired(env, "spring.datasource.username", "SPRING_DATASOURCE_USERNAME", errors);
        checkRequired(env, "spring.datasource.password", "SPRING_DATASOURCE_PASSWORD", errors);

        String jwtSecret = env.getProperty("app.auth.jwt.secret", "");
        if (jwtSecret.trim().getBytes(StandardCharsets.UTF_8).length < 32 || isPlaceholderOrDev(jwtSecret)) {
            errors.add("JWT_SECRET must be at least 32 bytes and not a development or example placeholder");
        }

        checkRequired(env, "spring.rabbitmq.username", "SPRING_RABBITMQ_USERNAME", errors);
        checkRequired(env, "spring.rabbitmq.password", "SPRING_RABBITMQ_PASSWORD", errors);

        checkRequired(env, "app.storage.endpoint", "MINIO_ENDPOINT", errors);
        checkRequired(env, "app.storage.access-key", "MINIO_ACCESS_KEY", errors);
        checkRequired(env, "app.storage.secret-key", "MINIO_SECRET_KEY", errors);

        boolean webhookWorkerEnabled = env.getProperty("app.github.worker-enabled", Boolean.class, true);
        if (webhookWorkerEnabled) {
            checkRequired(env, "app.github.webhook-secret", "GITHUB_WEBHOOK_SECRET", errors);
        }

        String corsOrigins = env.getProperty("app.auth.cors.allowed-origins", "").trim();
        if (corsOrigins.isEmpty() || "*".equals(corsOrigins) || isPlaceholderOrDev(corsOrigins)) {
            errors.add("CORS_ALLOWED_ORIGINS must be explicitly configured (not blank or '*')");
        }

        if (!errors.isEmpty()) {
            throw new IllegalStateException(
                    "Invalid production configuration for devpulse-backend: " + String.join("; ", errors)
            );
        }
    }

    private static void checkRequired(Environment env, String propKey, String envName, List<String> errors) {
        String value = env.getProperty(propKey, "").trim();
        if (value.isEmpty() || isPlaceholderOrDev(value)) {
            errors.add(envName + " must be configured and not a development or example placeholder");
        }
    }

    static boolean isPlaceholderOrDev(String value) {
        String lower = value.trim().toLowerCase(Locale.ROOT);
        for (String marker : FORBIDDEN_MARKERS) {
            if (lower.contains(marker)) {
                return true;
            }
        }
        return false;
    }
}
