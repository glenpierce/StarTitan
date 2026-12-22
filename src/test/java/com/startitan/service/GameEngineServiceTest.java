package com.startitan.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.corundumstudio.socketio.SocketIOClient;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class GameEngineServiceTest {

    private static final String ORION_ROUND_TRIP = """
        {"order":[{"type":"shipOrder","origin":"Orion","destination":"Orion","numberOfShips":"1","x":300,"y":300,"owner":4}]}
        """;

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

    @Test
    void shipOrderSendsFreshStateToTheOrderingPlayer() {
        SocketIOClient alice = client();
        var game = engine.createNewGame();
        engine.addNewPlayer(alice, game.id, "alice");

        engine.playerAction(alice.getSessionId().toString(), game.id, ORION_ROUND_TRIP);

        verify(alice).sendEvent(eq("state"), any(Object[].class));
    }

    @Test
    void ordersArrivingDuringTicksAreNeitherLostNorCorrupted() throws Exception {
        var game = engine.createNewGame();
        // Each order moves one ship out of neutral Orion and straight back, so the total must stay at 5.
        Callable<Boolean> orders = () -> {
            for (int i = 0; i < 2_000; i++) {
                engine.playerAction("nobody", game.id, ORION_ROUND_TRIP);
            }
            return true;
        };
        Callable<Boolean> ticks = () -> {
            for (int i = 0; i < 2_000; i++) {
                engine.gameLoop();
            }
            return true;
        };
        Callable<Boolean> reads = () -> {
            for (int i = 0; i < 500; i++) {
                if (engine.asJsonMap(game).equals("{}")) {
                    return false;
                }
            }
            return true;
        };

        var pool = Executors.newFixedThreadPool(4);
        try {
            for (var result : pool.invokeAll(List.of(orders, orders, ticks, reads), 30, TimeUnit.SECONDS)) {
                assertThat(result.get()).isTrue();
            }
        } finally {
            pool.shutdownNow();
        }
        engine.gameLoop();

        assertThat(game.map.getMAP()).noneMatch(object -> "ship".equals(object.type));
        assertThat(game.map.getMAP()).filteredOn(object -> "Orion".equals(object.id))
            .singleElement().satisfies(orion -> assertThat(orion.ships).isEqualTo(5));
    }

    private static SocketIOClient client() {
        SocketIOClient client = mock(SocketIOClient.class);
        when(client.getSessionId()).thenReturn(UUID.randomUUID());
        return client;
    }
}
