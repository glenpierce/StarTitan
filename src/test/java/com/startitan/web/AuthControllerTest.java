package com.startitan.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class AuthControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void signingUpLogsInAndLoggingOutReturnsToGuest() throws Exception {
        MockHttpSession session = new MockHttpSession();
        assertThat(submit("/createUser", "Zoe@Example.com", "long enough", "Zoe", session, 200)).isEqualTo("/");
        mockMvc.perform(get("/session/user").session(session))
            .andExpect(jsonPath("$.user").value("Zoe"))
            .andExpect(jsonPath("$.loggedIn").value(true));

        mockMvc.perform(post("/logout").session(session)).andExpect(status().isOk());
        assertThat(session.isInvalid()).isTrue();
        mockMvc.perform(get("/session/user")).andExpect(jsonPath("$.loggedIn").value(false));
    }

    @Test
    void emailCaseDoesNotMatter() throws Exception {
        submit("/createUser", "max@example.com", "long enough", "Max", new MockHttpSession(), 200);

        submit("/login", " MAX@example.com ", "long enough", null, new MockHttpSession(), 200);
        assertThat(submit("/createUser", "Max@Example.com", "another one", "Max", new MockHttpSession(), 409))
            .isEqualTo("There is already an account with that email.");
    }

    @Test
    void problemsAreExplained() throws Exception {
        MockHttpSession session = new MockHttpSession();
        assertThat(submit("/login", "nobody@example.com", "long enough", null, session, 401)).contains("don't match");
        assertThat(submit("/login", "", "", null, session, 400)).contains("Enter your email");
        assertThat(submit("/createUser", "not an email", "long enough", "A", session, 400)).contains("valid email");
        assertThat(submit("/createUser", "a@example.com", "short", "A", session, 400)).contains("at least 8");
        assertThat(submit("/createUser", "a@example.com", "x".repeat(73), "A", session, 400)).contains("too long");
        assertThat(submit("/createUser", "a@example.com", "long enough", "A".repeat(41), session, 400))
            .contains("at most 40");
        assertThat(session.getAttribute("user")).isNull();
    }

    private String submit(String path, String email, String password, String alias, MockHttpSession session,
                          int expectedStatus) throws Exception {
        String aliasField = alias == null ? "" : ",\"alias\":\"" + alias + "\"";
        return mockMvc.perform(post(path).session(session)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + email + "\",\"password\":\"" + password + "\"" + aliasField + "}"))
            .andExpect(status().is(expectedStatus))
            .andReturn().getResponse().getContentAsString();
    }
}
