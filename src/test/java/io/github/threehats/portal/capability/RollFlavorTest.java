package io.github.threehats.portal.capability;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.threehats.portal.capability.generated.GeneratedCapabilities;
import io.github.threehats.portal.format.RollFormatter;
import io.github.threehats.portal.interaction.AttachmentInput;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryRelayClient;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The flavor text of "Roll dice" is the text of a Discord user. Foundry shows a flavor as
 * HTML, thus the text goes to Foundry escaped, and the roll card shows it as the user typed it.
 */
class RollFlavorTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final CapabilityRegistry REGISTRY = CapabilityRegistry.of(OverlayLoader.fromClasspath());
    private static final String TYPED = "Bob's <b>big</b> hit & run";

    private final FoundryRelayClient relay = mock(FoundryRelayClient.class);

    /** Runs "Roll dice" with the real overlay entry, and gives the flavor that the relay gets. */
    @SuppressWarnings("unchecked")
    private String sentFlavor() throws Exception {
        when(relay.post(any(), anyString(), anyMap(), anyMap())).thenReturn(MAPPER.readTree("{}"));
        GuildConfig guild = new GuildConfig();
        guild.guildId = "1";
        guild.relayUrl = "http://relay.test";
        GrantedScopes scopes = GrantedScopes.of(GeneratedCapabilities.all().stream()
            .filter(Capability::hasScope).map(Capability::scope).toList());

        new CapabilityExecutor(relay, mock(AttachmentInput.class)).execute(CapabilityRequest.of(
            REGISTRY.find("post_roll"), guild, CallerLink.code("aBcDeFgH12345678", 1), scopes,
            Map.of("formula", "1d20", "flavor", TYPED)));

        ArgumentCaptor<Map<String, Object>> body = ArgumentCaptor.forClass(Map.class);
        verify(relay).post(any(), eq("/roll"), body.capture(), anyMap());
        return (String) body.getValue().get("flavor");
    }

    @Test
    void theFlavorGoesToFoundryAsTextAndNotAsMarkup() throws Exception {
        assertEquals("Bob&#39;s &lt;b&gt;big&lt;/b&gt; hit &amp; run", sentFlavor());
    }

    @Test
    void theRollCardShowsTheFlavorAsTheUserTypedIt() throws Exception {
        // The relay answers with the flavor that it got.
        ObjectNode answer = MAPPER.createObjectNode().put("flavor", sentFlavor());
        answer.putObject("roll").put("formula", "1d20").put("total", 12);

        MessageEmbed asTitle = RollFormatter.formatRoll(answer, null, "Kyra");
        MessageEmbed belowAHeading = RollFormatter.formatRoll(answer, "Roll dice", "Kyra");

        assertEquals(TYPED, asTitle.getTitle());
        assertTrue(belowAHeading.getDescription().startsWith("*" + TYPED + "*\n"), belowAHeading.getDescription());
    }
}
