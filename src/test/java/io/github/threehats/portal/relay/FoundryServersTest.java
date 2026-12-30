package io.github.threehats.portal.relay;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.persistence.ActorMessageRepository;
import io.github.threehats.portal.persistence.GuildConfig;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class FoundryServersTest {
    private final ObjectMapper json = new ObjectMapper();
    private final GuildConfig guild = guild("900");

    private static GuildConfig guild(String id) {
        GuildConfig result = new GuildConfig();
        result.guildId = id;
        result.relayUrl = "https://relay.example";
        return result;
    }

    private JsonNode clients() throws Exception {
        return json.readTree("""
            [
              {"customName":"Foundry01","clientId":"a","isOnline":true},
              {"customName":"foundry01","clientId":"old","isOnline":false},
              {"customName":"foundry02","clientId":"b","isOnline":true},
              {"customName":"foundry03","clientId":"c","isOnline":true},
              {"customName":"foundry010","clientId":"other","isOnline":true},
              {"worldTitle":"foundry01","instanceId":"foundry01","clientId":"unnamed","isOnline":true}
            ]
            """);
    }

    @Test
    void noListKeepsTheOriginalClientListAndManualSelection() throws Exception {
        FoundryServers servers = new FoundryServers(List.of());
        JsonNode all = clients();
        assertSame(all, servers.filter(guild, all));
        servers.select(guild, "other");
        assertTrue(servers.permits(guild));
    }

    @Test
    void onlyAnExactCustomNameMatchesAndOnlyOneWorldIsVisible() throws Exception {
        FoundryServers servers = new FoundryServers(List.of(" foundry01 "));
        guild.clientId = "b";
        assertFalse(servers.permits(guild));
        JsonNode allowed = servers.filter(guild, clients());
        assertEquals(1, allowed.size());
        assertEquals("a", allowed.get(0).path("clientId").asText());
        assertFalse(servers.permits(guild));
        assertNull(servers.currentClient(guild));
        assertThrows(RelayException.class, () -> servers.select(guild, "b"));
        servers.select(guild, "a");
        assertTrue(servers.permits(guild));
        assertEquals("foundry01", guild.foundryServer);
    }

    @Test
    void theServerStaysSelectedWhileItsWorldChanges() throws Exception {
        FoundryServers servers = new FoundryServers(List.of("foundry01", "foundry02", "foundry03"));
        assertEquals(3, servers.filter(guild, clients()).size());
        assertNull(servers.currentClient(guild));
        servers.select(guild, "b");
        servers.filter(guild, json.readTree("""
            [{"customName":"foundry01","clientId":"a","isOnline":true}]
            """));
        assertFalse(servers.permits(guild));
        assertNull(servers.currentClient(guild));
        servers.filter(guild, json.readTree("""
            [{"customName":"foundry02","clientId":"new","isOnline":true}]
            """));
        assertEquals("new", servers.currentClient(guild));
        assertFalse(servers.permits(guild));
        guild.sceneMessageId = "11";
        guild.encounterId = "22";
        guild.encounterMessageId = "33";
        servers.actorMessages = mock(ActorMessageRepository.class);
        servers.select(guild, "new");
        assertNull(guild.sceneMessageId);
        assertNull(guild.encounterId);
        assertNull(guild.encounterMessageId);
        verify(servers.actorMessages).delete("guildId", guild.guildId);
        assertTrue(servers.permits(guild));
    }

    @Test
    void ambiguousServersAndMissingMetadataAreRejected() throws Exception {
        FoundryServers servers = new FoundryServers(List.of("foundry01"));
        assertTrue(servers.filter(guild, json.readTree("""
            [{"customName":"Foundry01","clientId":"a","isOnline":true},
             {"customName":"foundry01","clientId":"b","isOnline":true},
             {"clientId":"c","isOnline":true}]
            """)).isEmpty());
        assertNull(servers.currentClient(guild));
        assertThrows(RelayException.class, () -> servers.select(guild, "a"));
    }

    @Test
    void worldIdsAndTitlesFollowOneServerWithoutCustomNames() throws Exception {
        FoundryServers servers = new FoundryServers(List.of("foundry01:campaign-a", " Foundry01 : The Lost City "));
        JsonNode first = servers.filter(guild, json.readTree("""
            [{"worldId":"campaign-a","worldTitle":"Campaign A","clientId":"a","isOnline":true},
             {"worldId":"campaign-b","worldTitle":"The Lost City","clientId":"b","isOnline":false},
             {"worldId":"campaign-ab","customName":"foundry01","clientId":"x","isOnline":true}]
            """));
        assertEquals(1, first.size());
        assertEquals("foundry01 / Campaign A", servers.label(first.get(0)));
        assertEquals("a", servers.currentClient(guild));
        servers.select(guild, "a");
        JsonNode second = servers.filter(guild, json.readTree("""
            [{"worldTitle":"THE LOST CITY","clientId":"b","isOnline":true}]
            """));
        assertEquals("foundry01 / THE LOST CITY", servers.label(second.get(0)));
        assertEquals("b", servers.currentClient(guild));
        assertFalse(servers.permits(guild));
        servers.select(guild, "b");
        assertTrue(servers.permits(guild));
    }

    @Test
    void neitherConflictingServersNorTwoActiveWorldsCanClaimTheSameRoute() throws Exception {
        FoundryServers servers = new FoundryServers(List.of("one:a", "one:b", "two:Same title", "three"));
        JsonNode allowed = servers.filter(guild, json.readTree("""
            [{"worldId":"a","worldTitle":"Same title","clientId":"x","isOnline":true},
             {"customName":"three","clientId":"z","isOnline":true}]
            """));
        assertEquals(1, allowed.size());
        assertEquals("z", allowed.get(0).path("clientId").asText());
        assertTrue(servers.filter(guild, json.readTree("""
            [{"worldId":"a","clientId":"x","isOnline":true},
             {"worldId":"b","clientId":"y","isOnline":true}]
            """)).isEmpty());
        assertThrows(RelayException.class, () -> servers.select(guild, "x"));
    }

    @Test
    void missingWorldOrServerInMappingDoesNotBroadenAccess() {
        assertThrows(IllegalArgumentException.class, () -> new FoundryServers(List.of("one: ")));
        assertThrows(IllegalArgumentException.class, () -> new FoundryServers(List.of(":campaign")));
    }

    @Test
    void aDifferentPairingOrCategoryCannotReuseTheDirectory() throws Exception {
        FoundryServers servers = new FoundryServers(List.of("foundry01"));
        servers.filter(guild, clients());
        assertEquals("a", servers.currentClient(guild));
        assertNull(servers.currentClient(guild("900/101")));
        GuildConfig other = guild("900");
        other.relayUrl = "https://other.example";
        assertNull(servers.currentClient(other));
        servers.forget("900");
        assertNull(servers.currentClient(guild));
    }
}
