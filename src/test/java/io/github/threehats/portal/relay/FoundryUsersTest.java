package io.github.threehats.portal.relay;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.persistence.GuildConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The user list has one shape for every caller, whatever envelope the relay sends. */
class FoundryUsersTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final GuildConfig guild = new GuildConfig();
    private FoundryCoreClient core;

    @BeforeEach
    void setUp() {
        guild.guildId = "900";
        core = new FoundryCoreClient();
        core.client = mock(FoundryRelayClient.class);
    }

    @Test
    void theDataEnvelopeGivesTheArray() throws Exception {
        answer("{\"data\": [{\"id\": \"u1\"}, {\"id\": \"u2\"}]}");

        assertEquals(List.of("u1", "u2"), ids(core.usersOrEmpty(guild)));
        assertTrue(core.getUsers(guild).isArray());
    }

    @Test
    void theUsersKeyGivesTheArray() throws Exception {
        answer("{\"users\": [{\"id\": \"u1\"}]}");

        assertEquals(List.of("u1"), ids(core.usersOrEmpty(guild)));
    }

    @Test
    void aWorldThatCannotAnswerGivesNoUser() {
        when(core.client.get(guild, "/users", Map.of())).thenThrow(new RelayException("Foundry is offline"));

        assertTrue(core.usersOrEmpty(guild).isEmpty());
    }

    private void answer(String json) throws Exception {
        when(core.client.get(guild, "/users", Map.of())).thenReturn(MAPPER.readTree(json));
    }

    private static List<String> ids(List<JsonNode> users) {
        return users.stream().map(user -> user.path("id").asText()).toList();
    }

    @Test
    void aReadWithALimitGivesTheLimitToTheCall() throws Exception {
        Duration limit = Duration.ofMillis(700);
        when(core.client.get(guild, "/users", Map.of(), limit)).thenReturn(MAPPER.readTree("[{\"id\": \"u1\"}]"));

        assertEquals(List.of("u1"), ids(core.usersOrEmpty(guild, limit)));
    }
}
