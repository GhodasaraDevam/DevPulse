package com.devpulse.backend;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("dev")
class DevpulseBackendApplicationTests {

    @Test
    void contextLoads() {
    }

    @Test
    void failsFastWhenJwtSecretIsMissingInNonDevProfile() {
        assertThatThrownBy(() -> new SpringApplicationBuilder(DevpulseBackendApplication.class)
                .web(WebApplicationType.NONE)
                .properties("app.auth.jwt.secret=")
                .run())
                .isInstanceOf(Exception.class);
    }
}
