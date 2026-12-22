package com.startitan.web;

import com.startitan.service.GameEngineService;
import jakarta.servlet.http.HttpSession;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class HomeController {

    private final GameEngineService gameEngineService;

    public HomeController(GameEngineService gameEngineService) {
        this.gameEngineService = gameEngineService;
    }

    @GetMapping("/session/user")
    public Map<String, String> getUser(HttpSession session) {
        String user = (String) session.getAttribute("user");
        if (user == null) {
            user = "Player_" + ThreadLocalRandom.current().nextInt(0, 100);
            session.setAttribute("user", user);
        }
        return Map.of("user", user);
    }

    @GetMapping(value = "/getGames", produces = MediaType.APPLICATION_JSON_VALUE)
    public Object getGames() {
        return gameEngineService.getGameIds();
    }

    @GetMapping(value = "/test", produces = MediaType.APPLICATION_JSON_VALUE)
    public Object test() {
        return gameEngineService.snapshotGames();
    }
}

