package com.startitan.web;

import com.startitan.service.LobbyService;
import com.startitan.web.dto.CreateLobbyRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class LobbyController {

    private final LobbyService lobbyService;

    public LobbyController(LobbyService lobbyService) {
        this.lobbyService = lobbyService;
    }

    @PostMapping("/welcome")
    public ResponseEntity<Void> createGame(@RequestBody CreateLobbyRequest request, HttpSession session) {
        String user = (String) session.getAttribute("user");
        if (user == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Not logged in");
        }

        if (request == null || request.gameName() == null || request.gameName().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Missing gameName");
        }

        lobbyService.createLobby(request.gameName(), user);
        return ResponseEntity.ok().build();
    }
}

