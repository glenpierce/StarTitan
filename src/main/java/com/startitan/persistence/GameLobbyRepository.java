package com.startitan.persistence;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GameLobbyRepository extends JpaRepository<GameLobby, Long> {
    List<GameLobby> findByStatusBetween(int minStatus, int maxStatus);
}

