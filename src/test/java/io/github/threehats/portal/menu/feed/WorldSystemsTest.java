package io.github.threehats.portal.menu.feed;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryRelayClient;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Proves that a guild that changes its world does not keep the system id of the world before. */
class WorldSystemsTest {

    /** A relay that answers {@code /world-info} with one system for each world. */
    private static final class OneSystemPerWorld extends FoundryRelayClient {

        int reads;

        @Override
        public JsonNode get(GuildConfig guild, String path, Map<String, String> queryParams) {
            reads++;
            ObjectNode answer = JsonNodeFactory.instance.objectNode();
            answer.putObject("data").putObject("system")
                .put("id", "world-pf2e".equals(guild.clientId) ? "pf2e" : "dnd5e");
            return answer;
        }
    }

    private static GuildConfig guild(String clientId) {
        GuildConfig guild = new GuildConfig();
        guild.guildId = "100";
        guild.clientId = clientId;
        return guild;
    }

    @Test
    void readsTheSystemAgainAfterAWorldChange() {
        OneSystemPerWorld relay = new OneSystemPerWorld();
        WorldSystems systems = WorldSystems.of(relay);

        assertEquals("pf2e", systems.systemId(guild("world-pf2e"), null));
        assertNull(systems.cachedSystemId(guild("world-dnd5e")));
        assertEquals("dnd5e", systems.systemId(guild("world-dnd5e"), null));
        assertEquals("dnd5e", systems.systemIdNow(guild("world-dnd5e"), null));
        assertEquals("pf2e", systems.cachedSystemId(guild("world-pf2e")));
        assertEquals(2, relay.reads);
    }
}
