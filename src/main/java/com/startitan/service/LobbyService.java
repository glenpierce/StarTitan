package com.startitan.service;

import com.startitan.persistence.GameLobby;
import com.startitan.persistence.GameLobbyRepository;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class LobbyService {

    private final GameLobbyRepository gameLobbyRepository;

    public LobbyService(GameLobbyRepository gameLobbyRepository) {
        this.gameLobbyRepository = gameLobbyRepository;
    }

    public List<GameLobby> findOpenLobbies() {
        return gameLobbyRepository.findByStatusBetween(0, 2);
    }

    public GameLobby createLobby(String gameName, String creator) {
        GameLobby lobby = new GameLobby();
        lobby.setName(gameName);
        lobby.setCreator(creator);
        lobby.setStatus(0);
        return gameLobbyRepository.save(lobby);
    }
}

