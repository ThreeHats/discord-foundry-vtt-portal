package io.github.threehats.portal.menu.feed;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.threehats.portal.format.Modals;
import io.github.threehats.portal.menu.MenuContext;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.relay.FoundryRelayClient;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Proves that a live list is a list that a Discord select accepts. */
class ChoiceListSourceTest {

    /** A relay whose world has 30 status effects, and that names the second one two times. */
    private static final class ManyStatuses extends FoundryRelayClient {

        @Override
        public JsonNode get(GuildConfig guild, String path, Map<String, String> queryParams) {
            ObjectNode answer = JsonNodeFactory.instance.objectNode();
            ArrayNode effects = answer.putArray("effects");
            for (int i = 1; i <= 30; i++) {
                effects.addObject().put("id", "status" + i).put("name", "Status " + i);
                if (i == 2) {
                    effects.addObject().put("id", "status2").put("name", "Status 2 again");
                }
            }
            return answer;
        }
    }

    @Test
    void aLiveListHoldsEachValueOneTimeAndStopsAtTheSelectLimit() {
        GuildConfig guild = new GuildConfig();
        guild.guildId = "100";
        guild.clientId = "world";
        GuildConfigRepository guilds = mock(GuildConfigRepository.class);
        when(guilds.findByGuildId("100")).thenReturn(Optional.of(guild));
        ChoiceListSource source = ChoiceListSource.of(guilds, new ManyStatuses());
        MenuContext ctx = new MenuContext("100", "discord-1", "foundry-1", true, "dnd5e", Set.of(), false);

        List<Modals.Choice> statuses = source.resolve(ChoiceListSource.STATUSES, ctx);

        Set<String> values = new HashSet<>();
        statuses.forEach(choice -> values.add(choice.value()));
        assertEquals(ChoiceListSource.MAX_OPTIONS, statuses.size());
        assertEquals(statuses.size(), values.size(), "each value one time");
        assertEquals("status25", statuses.get(statuses.size() - 1).value());
    }
}
