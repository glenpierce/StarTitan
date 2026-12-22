package com.startitan.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.corundumstudio.socketio.SocketIOClient;
import com.startitan.service.GameEngineService;
import com.startitan.service.Player;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class HomeControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private GameEngineService gameEngineService;

    @Test
    void sessionUserEndpointReturnsUser() throws Exception {
        mockMvc.perform(get("/session/user"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.user").exists())
            .andExpect(jsonPath("$.token").exists());
    }

    @Test
    void listingGamesDoesNotCreateASession() throws Exception {
        // Otherwise it could race with /session/user and replace the player's identity.
        var result = mockMvc.perform(get("/getGames")).andExpect(status().isOk()).andReturn();
        assertThat(result.getRequest().getSession(false)).isNull();
    }

    @Test
    void testEndpointSerializesGamesWithConnectedPlayers() throws Exception {
        SocketIOClient socket = Mockito.mock(SocketIOClient.class);
        Mockito.when(socket.getSessionId()).thenReturn(UUID.randomUUID());
        var game = gameEngineService.createNewGame("Test game");
        gameEngineService.addNewPlayer(socket, game.id, new Player("guest:alice", "alice"));

        mockMvc.perform(get("/test"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].playerNames[0]").value("alice"))
            .andExpect(jsonPath("$[0].sockets").doesNotExist());
    }
}

