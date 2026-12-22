package com.startitan.web;

import com.startitan.service.GameEngineService;
import com.startitan.service.GameEngineService.GameSummary;
import com.startitan.service.Player;
import com.startitan.service.PlayerTokenService;
import jakarta.servlet.http.HttpSession;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.SessionAttribute;

@RestController
public class HomeController {

    private final GameEngineService gameEngineService;
    private final PlayerTokenService playerTokenService;

    public HomeController(GameEngineService gameEngineService, PlayerTokenService playerTokenService) {
        this.gameEngineService = gameEngineService;
        this.playerTokenService = playerTokenService;
    }

    @GetMapping("/session/user")
    public Map<String, Object> getUser(HttpSession session) {
        String user = (String) session.getAttribute("user");
        if (user == null) {
            user = "Player_" + ThreadLocalRandom.current().nextInt(1_000, 10_000);
            session.setAttribute("user", user);
            session.setAttribute("playerKey", "guest:" + UUID.randomUUID());
        }
        String playerKey = (String) session.getAttribute("playerKey");
        String displayName = (String) session.getAttribute("displayName");
        String name = displayName == null ? user : displayName;
        return Map.of("user", name, "loggedIn", playerKey.startsWith("user:"), "token", playerTokenService.issue(new Player(playerKey, name)));
    }

    @GetMapping(value = "/getGames", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<GameSummary> getGames(@SessionAttribute(name = "playerKey", required = false) String playerKey) {
        return gameEngineService.listGames(playerKey);
    }

    @GetMapping(value = "/test", produces = MediaType.APPLICATION_JSON_VALUE)
    public String test() {
        return gameEngineService.gamesAsJson();
    }
}

