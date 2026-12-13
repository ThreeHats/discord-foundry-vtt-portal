package io.github.threehats.portal.relay;

import io.github.threehats.portal.persistence.GuildConfig;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** The sheet read of a party roster gives its time limit to the relay call. */
class FoundryDnd5eClientTest {

    private final GuildConfig guild = new GuildConfig();

    @Test
    @SuppressWarnings("unchecked")
    void aSheetReadWithALimitGivesTheLimitToTheCall() {
        FoundryDnd5eClient dnd5e = new FoundryDnd5eClient();
        dnd5e.client = mock(FoundryRelayClient.class);
        Duration limit = Duration.ofMillis(700);

        dnd5e.getActorDetails(guild, "Actor.vex", "u-alice", limit);

        ArgumentCaptor<Map<String, String>> query = ArgumentCaptor.forClass(Map.class);
        verify(dnd5e.client).get(eq(guild), eq("/dnd5e/get-actor-details"), query.capture(), eq(limit));
        assertEquals("Actor.vex", query.getValue().get("actorUuid"));
        assertEquals("u-alice", query.getValue().get("userId"));
    }
}
