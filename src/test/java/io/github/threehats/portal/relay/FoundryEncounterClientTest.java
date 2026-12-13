package io.github.threehats.portal.relay;

import io.github.threehats.portal.persistence.GuildConfig;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** The encounter list goes to Foundry with the user who reads it. */
class FoundryEncounterClientTest {

    private final GuildConfig guild = new GuildConfig();

    private FoundryEncounterClient client() {
        FoundryEncounterClient encounters = new FoundryEncounterClient();
        encounters.client = mock(FoundryRelayClient.class);
        return encounters;
    }

    @Test
    void theListCallSendsTheFoundryUser() {
        FoundryEncounterClient encounters = client();

        encounters.listEncounters(guild, "f7");

        verify(encounters.client).get(guild, "/encounters", Map.of("userId", "f7"));
    }

    @Test
    void aListCallWithNoUserSendsNoUserId() {
        FoundryEncounterClient encounters = client();

        encounters.listEncounters(guild, null);

        verify(encounters.client).get(guild, "/encounters", Map.of());
    }
}
