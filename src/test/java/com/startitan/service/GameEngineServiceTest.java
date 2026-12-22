package com.startitan.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import com.corundumstudio.socketio.SocketIOClient;
import com.startitan.service.GameEngineService.GameSession;
import com.startitan.service.GameEngineService.MapObject;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class GameEngineServiceTest {

    private final GameEngineService engine = new GameEngineService();

    @Test
    void soloGameStartsImmediately() {
        SocketIOClient alice = client();
        var game = engine.createNewGame("Test game");
        engine.addNewPlayer(alice, game.id, guest("alice"));

        verify(alice).sendEvent(eq("state"), any(Object[].class));

        engine.gameLoop();

        assertThat(game.map.getPlayerData().get(0).credits).isEqualTo(1);
        verify(alice, times(2)).sendEvent(eq("state"), any(Object[].class));
    }

    @Test
    void gamePausesOnlyWhenEveryoneLeavesAndResumesOnRejoin() {
        SocketIOClient alice = client();
        SocketIOClient bob = client();
        var game = engine.createNewGame("Test game");
        engine.addNewPlayer(alice, game.id, guest("alice"));
        engine.addNewPlayer(bob, game.id, guest("bob"));

        engine.removePlayer(alice.getSessionId().toString());
        engine.gameLoop();
        assertThat(game.map.getPlayerData().get(0).credits).isEqualTo(1);

        engine.removePlayer(bob.getSessionId().toString());
        engine.gameLoop();
        assertThat(game.map.getPlayerData().get(0).credits).isEqualTo(1);

        engine.addNewPlayer(client(), game.id, guest("alice"));
        engine.gameLoop();
        assertThat(game.map.getPlayerData().get(0).credits).isEqualTo(2);
    }

    @Test
    void missingGameIdFallsBackToNewestGame() {
        engine.addNewPlayer(client(), null, guest("nobody"));

        engine.createNewGame("Test game");
        var newest = engine.createNewGame("Test game");
        engine.addNewPlayer(client(), null, guest("alice"));

        assertThat(newest.playerNames).containsExactly("alice");
    }

    @Test
    void shipOrderSendsFreshStateToTheOrderingPlayer() {
        SocketIOClient alice = client();
        var game = engine.createNewGame("Test game");
        engine.addNewPlayer(alice, game.id, guest("alice"));

        order(alice, game, shipOrder(home(game, 0), "Orion", 0));

        verify(alice, times(2)).sendEvent(eq("state"), any(Object[].class));
    }

    @Test
    void ordersArrivingDuringTicksAreNeitherLostNorCorrupted() throws Exception {
        var game = engine.createNewGame("Test game");
        SocketIOClient alice = mock(SocketIOClient.class, withSettings().stubOnly());
        when(alice.getSessionId()).thenReturn(UUID.randomUUID());
        engine.addNewPlayer(alice, game.id, guest("alice"));
        MapObject home = home(game, 0);
        home.industry = 0;
        home.ships = 1_000_000;
        // Each order moves one ship out of the star and straight back, so the total must not change.
        String roundTrip = shipOrder(home, home.id, 1);
        Callable<Boolean> orders = () -> {
            for (int i = 0; i < 2_000; i++) {
                order(alice, game, roundTrip);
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
        assertThat(home.ships).isEqualTo(1_000_000);
    }

    @Test
    void playersCannotCommandStarsTheyDoNotOwn() {
        SocketIOClient alice = client();
        SocketIOClient stranger = client();
        var game = engine.createNewGame("Test game");
        engine.addNewPlayer(alice, game.id, guest("alice"));
        engine.addNewPlayer(client(), game.id, guest("bob"));
        MapObject bobsStar = home(game, 1);
        bobsStar.ships = 10;
        game.map.getPlayerData().forEach(player -> player.credits = 10);
        int objects = game.map.getMAP().size();

        for (SocketIOClient sender : List.of(alice, stranger)) {
            order(sender, game, shipOrder(bobsStar, "Orion", 5));
            for (String field : List.of("industry", "science", "economy")) {
                order(sender, game, "{'type':'increment','id':'%s','%s':'1'}".formatted(bobsStar.id, field));
            }
        }

        assertThat(game.map.getMAP()).hasSize(objects);
        assertThat(bobsStar.ships).isEqualTo(10);
        assertThat(List.of(bobsStar.industry, bobsStar.science, bobsStar.economy)).containsOnly(1);
        assertThat(game.map.getPlayerData()).allMatch(player -> player.credits == 10);
    }

    @Test
    void shipOrdersMustBeAffordableAndUseTheStarsOwnPositionAndOwner() {
        SocketIOClient alice = client();
        var game = engine.createNewGame("Test game");
        engine.addNewPlayer(alice, game.id, guest("alice"));
        MapObject home = home(game, 0);
        home.ships = 5;
        int objects = game.map.getMAP().size();

        order(alice, game, shipOrder(home, "Orion", 6));
        order(alice, game, shipOrder(home, "Orion", 0));
        order(alice, game, shipOrder(home, "Orion", -3));
        order(alice, game, shipOrder(home, "Nowhere", 1));
        assertThat(home.ships).isEqualTo(5);
        assertThat(game.map.getMAP()).hasSize(objects);

        order(alice, game, shipOrder(home, "Orion", 5));
        assertThat(home.ships).isZero();
        MapObject ship = game.map.getMAP().get(objects);
        assertThat(ship.ships).isEqualTo(5);
        assertThat(ship.owner).isZero();
        assertThat(ship.x).isEqualTo(home.x);
        assertThat(ship.y).isEqualTo(home.y);
    }

    @Test
    void ownerCanUpgradeAndResearch() {
        SocketIOClient alice = client();
        var game = engine.createNewGame("Test game");
        engine.addNewPlayer(alice, game.id, guest("alice"));
        MapObject home = home(game, 0);
        var data = game.map.getPlayerData().get(0);
        data.credits = 1;

        order(alice, game, "{'type':'increment','id':'%s','economy':'1'}".formatted(home.id));
        order(alice, game, "{'type':'increment','id':'%s','economy':'1'}".formatted(home.id));
        order(alice, game, "{'type':'researchTarget','tech':'weapons'}");
        order(alice, game, "{'type':'researchTarget','tech':'bogus'}");

        assertThat(home.economy).isEqualTo(2);
        assertThat(data.credits).isZero();
        assertThat(data.researchTarget).isEqualTo("weapons");
    }

    @Test
    void fifthPlayerIsRejectedButSeatedPlayersCanRejoin() {
        var game = engine.createNewGame("Test game");
        for (String name : List.of("a", "b", "c", "d")) {
            engine.addNewPlayer(client(), game.id, guest(name));
        }
        SocketIOClient fifth = client();
        engine.addNewPlayer(fifth, game.id, guest("e"));
        SocketIOClient returning = client();
        engine.addNewPlayer(returning, game.id, guest("b"));

        verify(fifth).sendEvent("joinRejected", "That game is full.");
        verify(returning).sendEvent("playerAdded", game.id, 1);
        assertThat(game.playerNames).containsExactly("a", "b", "c", "d");
    }

    @Test
    void sameDisplayNameDoesNotTakeOverASeat() {
        var game = engine.createNewGame("Test game");
        SocketIOClient second = client();
        engine.addNewPlayer(client(), game.id, new Player("guest:1", "Player_7"));
        engine.addNewPlayer(second, game.id, new Player("guest:2", "Player_7"));

        verify(second).sendEvent("playerAdded", game.id, 1);
    }

    @Test
    void broadcastStateDoesNotRevealSocketIds() {
        SocketIOClient alice = client();
        var game = engine.createNewGame("Test game");
        engine.addNewPlayer(alice, game.id, guest("alice"));

        String socketId = alice.getSessionId().toString();
        assertThat(engine.asJsonMap(game)).doesNotContain(socketId);
        assertThat(engine.gamesAsJson()).doesNotContain(socketId).doesNotContain("guest:alice");
    }

    @Test
    void everyoneSeesWhoIsPlayingAsSoonAsPlayersComeAndGo() {
        SocketIOClient alice = client();
        SocketIOClient bob = client();
        var game = engine.createNewGame("Test game");
        engine.addNewPlayer(alice, game.id, guest("alice"));
        engine.addNewPlayer(bob, game.id, guest("bob"));

        var players = game.map.getPlayerData();
        assertThat(players.get(1).name).isEqualTo("bob");
        assertThat(players.get(1).connected).isTrue();
        assertThat(players.get(2).name).isNull();

        engine.removePlayer(bob.getSessionId().toString());
        assertThat(players.get(1).connected).isFalse();
        verify(alice, times(3)).sendEvent(eq("state"), any(Object[].class));
    }

    @Test
    void starsAreNeverCrowded() {
        for (int round = 0; round < 50; round++) {
            var stars = engine.createNewGame("Test game").map.getMAP();
            assertThat(stars).hasSize(41);
            for (int i = 0; i < stars.size(); i++) {
                for (int j = i + 1; j < stars.size(); j++) {
                    MapObject a = stars.get(i);
                    MapObject b = stars.get(j);
                    assertThat(Math.hypot(a.x - b.x, a.y - b.y)).isGreaterThanOrEqualTo(55);
                }
            }
        }
    }

    @Test
    void gameListShowsNamesPlayersAndWhichGamesAreYours() {
        SocketIOClient alice = client();
        var game = engine.createNewGame("Andromeda");
        engine.addNewPlayer(alice, game.id, guest("alice"));
        engine.addNewPlayer(client(), game.id, guest("bob"));
        engine.removePlayer(alice.getSessionId().toString());

        assertThat(engine.listGames("guest:alice")).containsExactly(
            new GameEngineService.GameSummary(game.id, "Andromeda", List.of("alice", "bob"), 4, 1, true));
        assertThat(engine.listGames("guest:carol").get(0).yours()).isFalse();
        assertThat(engine.listGames(null).get(0).yours()).isFalse();
    }

    private static Player guest(String name) {
        return new Player("guest:" + name, name);
    }

    private static MapObject home(GameSession game, int seat) {
        return game.map.getMAP().stream().filter(object -> object.owner == seat).findFirst().orElseThrow();
    }

    /** Claims a bogus position and owner, which the server must ignore. */
    private static String shipOrder(MapObject origin, String destination, int ships) {
        return "{'type':'shipOrder','origin':'%s','destination':'%s','numberOfShips':'%d','x':1,'y':1,'owner':3}"
            .formatted(origin.id, destination, ships);
    }

    private void order(SocketIOClient sender, GameSession game, String order) {
        String json = "{'order':[" + order + "]}";
        engine.playerAction(sender.getSessionId().toString(), game.id, json.replace('\'', '"'));
    }

    private static SocketIOClient client() {
        SocketIOClient client = mock(SocketIOClient.class);
        when(client.getSessionId()).thenReturn(UUID.randomUUID());
        return client;
    }
}
