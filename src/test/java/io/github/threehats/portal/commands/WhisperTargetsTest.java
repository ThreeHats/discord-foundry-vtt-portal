package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.format.Modals;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryCoreClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The store of the Foundry users that the Whisper form lists. */
class WhisperTargetsTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** The store is static, thus each test has a guild of its own. */
    private static final AtomicInteger GUILDS = new AtomicInteger(4200);

    private final GuildConfig guild = new GuildConfig();
    private final ChatCommands chat = new ChatCommands();

    @BeforeEach
    void setUp() {
        guild.guildId = String.valueOf(GUILDS.incrementAndGet());
        guild.clientId = "world-a";
        chat.coreClient = mock(FoundryCoreClient.class);
    }

    private static List<JsonNode> users(String... names) {
        List<JsonNode> out = new ArrayList<>();
        for (String name : names) {
            out.add(MAPPER.createObjectNode().put("id", "id-" + name).put("name", name));
        }
        return out;
    }

    private List<String> labels() {
        return chat.whisperTargets(guild).stream().map(Modals.Choice::label).toList();
    }

    @Test
    void aSecondReadOfTheSameWorldUsesTheStore() {
        when(chat.coreClient.usersOrEmpty(guild)).thenReturn(users("Bob"));

        assertEquals(List.of("Bob"), labels());
        assertEquals(List.of("Bob"), labels());

        verify(chat.coreClient, times(1)).usersOrEmpty(guild);
    }

    @Test
    void aChangeOfTheWorldDoesNotGiveTheUsersOfTheOldWorld() {
        when(chat.coreClient.usersOrEmpty(guild)).thenReturn(users("Bob"), users("Ann"));
        assertEquals(List.of("Bob"), labels());

        guild.clientId = "world-b";

        assertEquals(List.of("Ann"), labels());
    }

    @Test
    void anEmptyAnswerIsNotStored() {
        when(chat.coreClient.usersOrEmpty(guild)).thenReturn(List.of(), users("Bob"));

        assertEquals(List.of(), labels());
        assertEquals(List.of("Bob"), labels());
    }

    @Test
    void theListHoldsEachUserOfALargeWorld() {
        String[] names = new String[30];
        for (int i = 0; i < names.length; i++) names[i] = "User " + i;
        when(chat.coreClient.usersOrEmpty(guild)).thenReturn(users(names));

        assertEquals(30, labels().size());
    }
}
