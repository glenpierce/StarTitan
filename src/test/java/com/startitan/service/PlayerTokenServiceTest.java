package com.startitan.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PlayerTokenServiceTest {

    private final PlayerTokenService tokens = new PlayerTokenService();

    @Test
    void verifiesItsOwnTokens() {
        Player player = new Player("user:zoë@example.com", "zoë.z");
        assertThat(tokens.verify(tokens.issue(player))).contains(player);
    }

    @Test
    void rejectsForgedOrMalformedTokens() {
        String alice = tokens.issue(new Player("user:alice", "alice"));
        String bob = tokens.issue(new Player("user:bob", "bob"));
        String forged = bob.substring(0, bob.lastIndexOf('.')) + alice.substring(alice.lastIndexOf('.'));

        assertThat(tokens.verify(forged)).isEmpty();
        assertThat(tokens.verify(new PlayerTokenService().issue(new Player("user:alice", "alice")))).isEmpty();
        for (String bad : new String[] {null, "", "alice", "..", "a.b.!"}) {
            assertThat(tokens.verify(bad)).isEmpty();
        }
    }
}
