package com.startitan.websocket;

import com.corundumstudio.socketio.Configuration;
import com.corundumstudio.socketio.SocketIOServer;
import com.startitan.config.SocketIoProperties;
import com.startitan.service.GameEngineService;
import com.startitan.service.Player;
import com.startitan.service.PlayerTokenService;
import com.startitan.web.dto.CreateGameMessage;
import com.startitan.web.dto.PlayerJoinMessage;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;

@Component
public class SocketIoServer {

    private static final String UNKNOWN_PLAYER = "Your session has expired. Please reload the page.";

    private static final int MAX_GAME_NAME = 40;

    private final SocketIOServer server;

    public SocketIoServer(SocketIoProperties socketIoProperties, GameEngineService gameEngineService,
                          PlayerTokenService playerTokenService) {
        Configuration configuration = new Configuration();
        configuration.setHostname(socketIoProperties.host());
        configuration.setPort(socketIoProperties.port());
        configuration.setOrigin("*");

        this.server = new SocketIOServer(configuration);

        server.addConnectListener(client -> {
            // Connection acknowledged by Socket.IO handshake.
        });

        server.addEventListener("createNewGame", CreateGameMessage.class, (client, data, ackSender) ->
            playerTokenService.verify(data.token()).ifPresentOrElse(player -> {
                var game = gameEngineService.createNewGame(gameName(data.name(), player));
                gameEngineService.addNewPlayer(client, game.id, player);
            }, () -> client.sendEvent("joinRejected", UNKNOWN_PLAYER))
        );

        server.addEventListener("playerJoin", PlayerJoinMessage.class, (client, data, ackSender) ->
            playerTokenService.verify(data.token()).ifPresentOrElse(
                player -> gameEngineService.addNewPlayer(client, data.selectedGameId(), player),
                () -> client.sendEvent("joinRejected", UNKNOWN_PLAYER))
        );

        // Clients send two arguments: emit("playerAction", gameId, orderJson).
        server.addMultiTypeEventListener("playerAction", (client, data, ackSender) ->
            gameEngineService.playerAction(client.getSessionId().toString(), data.get(0), data.get(1)),
            Integer.class, String.class
        );

        server.addDisconnectListener(client -> gameEngineService.removePlayer(client.getSessionId().toString()));

        server.start();
    }

    private static String gameName(String requested, Player player) {
        String name = requested == null ? "" : requested.strip();
        if (name.isEmpty()) {
            return player.name() + "'s game";
        }
        return name.length() > MAX_GAME_NAME ? name.substring(0, MAX_GAME_NAME) : name;
    }

    @PreDestroy
    public void stop() {
        server.stop();
    }
}

