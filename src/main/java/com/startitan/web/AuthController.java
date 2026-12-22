package com.startitan.web;

import com.startitan.service.AuthService;
import com.startitan.web.dto.CreateUserRequest;
import com.startitan.web.dto.LoginRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Successful responses contain the page to go to next; failures contain a message to show the player. */
@RestController
public class AuthController {

    private static final int MAX_EMAIL = 254;
    private static final int MAX_ALIAS = 40;
    private static final int MIN_PASSWORD = 8;
    private static final int MAX_PASSWORD_BYTES = 72; // bcrypt cannot use more

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/login")
    public ResponseEntity<String> login(@RequestBody LoginRequest login, HttpServletRequest request) {
        String email = normalizeEmail(login.username());
        if (email.isEmpty() || isEmpty(login.password())) {
            return problem(HttpStatus.BAD_REQUEST, "Enter your email and password.");
        }
        if (!authService.login(email, login.password())) {
            return problem(HttpStatus.UNAUTHORIZED, "That email and password don't match.");
        }
        startSession(request, email);
        return ResponseEntity.ok("/");
    }

    @PostMapping("/createUser")
    public ResponseEntity<String> createUser(@RequestBody CreateUserRequest user, HttpServletRequest request) {
        String email = normalizeEmail(user.username());
        String alias = user.alias() == null ? "" : user.alias().strip();
        if (!email.matches("[^@\\s]+@[^@\\s]+") || email.length() > MAX_EMAIL) {
            return problem(HttpStatus.BAD_REQUEST, "Enter a valid email address.");
        }
        if (alias.length() > MAX_ALIAS) {
            return problem(HttpStatus.BAD_REQUEST, "Use at most " + MAX_ALIAS + " characters for your player name.");
        }
        if (isEmpty(user.password()) || user.password().length() < MIN_PASSWORD) {
            return problem(HttpStatus.BAD_REQUEST, "Use at least " + MIN_PASSWORD + " characters for your password.");
        }
        if (user.password().getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES) {
            return problem(HttpStatus.BAD_REQUEST, "That password is too long.");
        }
        if (!authService.createUser(email, user.password(), alias)) {
            return problem(HttpStatus.CONFLICT, "There is already an account with that email.");
        }
        startSession(request, email);
        return ResponseEntity.ok("/");
    }

    @PostMapping("/logout")
    public ResponseEntity<String> logout(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        return ResponseEntity.ok("/");
    }

    private void startSession(HttpServletRequest request, String email) {
        HttpSession session = request.getSession();
        request.changeSessionId(); // An id known before login must not become a logged-in one.
        session.setAttribute("user", email);
        session.setAttribute("displayName", authService.displayName(email));
        session.setAttribute("playerKey", "user:" + email);
    }

    private static ResponseEntity<String> problem(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(message);
    }

    private static String normalizeEmail(String email) {
        return email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
    }

    private static boolean isEmpty(String value) {
        return value == null || value.isEmpty();
    }
}
