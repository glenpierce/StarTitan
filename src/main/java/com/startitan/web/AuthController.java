package com.startitan.web;

import com.startitan.service.AuthService;
import com.startitan.web.dto.CreateUserRequest;
import com.startitan.web.dto.LoginRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/login")
    public ResponseEntity<String> login(@RequestBody LoginRequest request, HttpSession session) {
        if (request == null || request.username() == null || request.password() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Missing username/password");
        }

        boolean authenticated = authService.login(request.username(), request.password());
        if (!authenticated) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials");
        }

        session.setAttribute("user", request.username());
        session.setAttribute("displayName", authService.displayName(request.username()));
        session.setAttribute("playerKey", "user:" + request.username());
        return ResponseEntity.ok("/welcome");
    }

    @PostMapping("/createUser")
    public ResponseEntity<Void> createUser(@RequestBody CreateUserRequest request) {
        if (request == null || request.username() == null || request.password() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Missing required fields");
        }

        if (!authService.createUser(request.username(), request.password(), request.alias())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "User already exists");
        }
        return ResponseEntity.ok().build();
    }
}

