package com.startitan.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class AuthServiceTest {

    @Autowired
    private AuthService authService;

    @Test
    void createUserAndLoginRoundTrip() {
        authService.createUser("alice@example.com", "secret", "Alice");

        assertThat(authService.login("alice@example.com", "secret")).isTrue();
        assertThat(authService.login("alice@example.com", "wrong")).isFalse();
    }

    @Test
    void displayNameNeverExposesTheEmailAddress() {
        authService.createUser("carol@example.com", "secret", "Carol");
        authService.createUser("dave@example.com", "secret", "");

        assertThat(authService.displayName("carol@example.com")).isEqualTo("Carol");
        assertThat(authService.displayName("dave@example.com")).isEqualTo("dave");
    }

    @Test
    void createUserDoesNotOverwriteExistingAccount() {
        assertThat(authService.createUser("bob@example.com", "original", "Bob")).isTrue();
        assertThat(authService.createUser("bob@example.com", "hijacked", "Mallory")).isFalse();

        assertThat(authService.login("bob@example.com", "original")).isTrue();
        assertThat(authService.login("bob@example.com", "hijacked")).isFalse();
    }
}

