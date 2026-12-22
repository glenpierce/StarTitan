package com.startitan.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.corundumstudio.socketio.SocketIOClient;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class GameEngineServiceTest {

    private final GameEngineService engine = new GameEngineService();

    @Test
    void soloGameStartsImmediately() {
        SocketIOClient alice = client();
        var game = engine.createNewGame();
        engine.addNewPlayer(alice, game.id, "alice");

        engine.gameLoop();

        assertThat(game.map.getPlayerData().get(0).credits).isEqualTo(1);
        verify(alice).sendEvent(eq("state"), any(Object[].class));
    }

    @Test
    void gamePausesOnlyWhenEveryoneLeavesAndResumesOnRejoin() {
        SocketIOClient alice = client();
        SocketIOClient bob = client();
        var game = engine.createNewGame();
        engine.addNewPlayer(alice, game.id, "alice");
        engine.addNewPlayer(bob, game.id, "bob");

        engine.removePlayer(alice.getSessionId().toString());
        engine.gameLoop();
        assertThat(game.map.getPlayerData().get(0).credits).isEqualTo(1);

        engine.removePlayer(bob.getSessionId().toString());
        engine.gameLoop();
        assertThat(game.map.getPlayerData().get(0).credits).isEqualTo(1);

        engine.addNewPlayer(client(), game.id, "alice");
        engine.gameLoop();
        assertThat(game.map.getPlayerData().get(0).credits).isEqualTo(2);
    }

    @Test
    void missingGameIdFallsBackToNewestGame() {
        engine.addNewPlayer(client(), null, "nobody");

        engine.createNewGame();
        var newest = engine.createNewGame();
        engine.addNewPlayer(client(), null, "alice");

        assertThat(newest.playerNames).containsExactly("alice");
    }

    private static SocketIOClient client() {
        SocketIOClient client = mock(SocketIOClient.class);
        when(client.getSessionId()).thenReturn(UUID.randomUUID());
        return client;
    }
}
