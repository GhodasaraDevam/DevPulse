package com.devpulse.backend.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;

class CloudRuntimePortConfigTest {

    @Test
    void applicationPropertiesUsesPortEnvWithLocalDefault8080AndBindsAllInterfaces() throws IOException {
        Properties props = loadProperties("application.properties");

        assertThat(props.getProperty("server.port")).isEqualTo("${PORT:8080}");
        assertThat(props.getProperty("server.address")).isEqualTo("${SERVER_ADDRESS:0.0.0.0}");

        MockEnvironment localEnv = new MockEnvironment();
        assertThat(localEnv.resolvePlaceholders(props.getProperty("server.port"))).isEqualTo("8080");
        assertThat(localEnv.resolvePlaceholders(props.getProperty("server.address"))).isEqualTo("0.0.0.0");

        MockEnvironment renderEnv = new MockEnvironment().withProperty("PORT", "10000");
        assertThat(renderEnv.resolvePlaceholders(props.getProperty("server.port"))).isEqualTo("10000");
    }

    @Test
    void devProfileDoesNotOverrideRenderPortBinding() throws IOException {
        Properties devProps = loadProperties("application-dev.properties");

        assertThat(devProps.containsKey("server.port")).isFalse();
        assertThat(devProps.containsKey("server.address")).isFalse();
    }

    private Properties loadProperties(String classpathLocation) throws IOException {
        Properties props = new Properties();
        ClassPathResource resource = new ClassPathResource(classpathLocation);
        try (InputStream in = resource.getInputStream()) {
            props.load(in);
        }
        return props;
    }
}
