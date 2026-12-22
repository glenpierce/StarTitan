package com.startitan.websocket;

import com.corundumstudio.socketio.Configuration;
import com.corundumstudio.socketio.SocketIOServer;
import com.startitan.config.SocketIoProperties;
import com.startitan.service.GameEngineService;
import com.startitan.web.dto.PlayerJoinMessage;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;

@Component
public class SocketIoServer {

    private final SocketIOServer server;

    public SocketIoServer(SocketIoProperties socketIoProperties, GameEngineService gameEngineService) {
        Configuration configuration = new Configuration();
        configuration.setHostname(socketIoProperties.host());
        configuration.setPort(socketIoProperties.port());
        configuration.setOrigin("*");

        this.server = new SocketIOServer(configuration);

        server.addConnectListener(client -> {
            // Connection acknowledged by Socket.IO handshake.
        });

        server.addEventListener("createNewGame", String.class, (client, userName, ackSender) -> {
            var game = gameEngineService.createNewGame();
            gameEngineService.addNewPlayer(client, game.id, userName);
            client.sendEvent("state", gameEngineService.asJsonMap(game));
        });

        server.addEventListener("playerJoin", PlayerJoinMessage.class, (client, data, ackSender) ->
            gameEngineService.addNewPlayer(client, data.selectedGameId(), data.user())
        );

        // Clients send two arguments: emit("playerAction", gameId, orderJson).
        server.addMultiTypeEventListener("playerAction", (client, data, ackSender) ->
            gameEngineService.playerAction(client.getSessionId().toString(), data.get(0), data.get(1)),
            Integer.class, String.class
        );

        server.addDisconnectListener(client -> gameEngineService.removePlayer(client.getSessionId().toString()));

        server.start();
    }

    @PreDestroy
    public void stop() {
        server.stop();
    }
}

