package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.interaction.TestBotInteraction;
import io.github.threehats.portal.interaction.TestBotSelectInteraction;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.persistence.InteractionWorld;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryServers;
import io.github.threehats.portal.relay.RelayException;
import io.github.threehats.portal.service.GuildContextService;
import net.dv8tion.jda.api.components.selections.StringSelectMenu;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SwitchWorldCommandTest {
    private final SwitchWorldCommand command = new SwitchWorldCommand();
    private final GuildConfig shared = new GuildConfig();
    private final TestBotInteraction event = new TestBotInteraction("switch-world", "42", "900/101", false, Map.of());
    private final ObjectMapper json = new ObjectMapper();

    @BeforeEach
    void setup() {
        shared.guildId = "900/101";
        shared.clientId = "a";
        command.context = mock(GuildContextService.class);
        command.core = mock(FoundryCoreClient.class);
        command.guilds = mock(GuildConfigRepository.class);
        command.world = mock(InteractionWorld.class);
        command.sheets = mock(SheetHub.class);
        command.servers = new FoundryServers(List.of("foundry01:first", "foundry02:other"));
        when(command.context.resolve(event)).thenReturn(Optional.of(shared));
        when(command.guilds.findShared(shared.guildId)).thenReturn(Optional.of(shared));
    }

    @Test
    void theOnlyAllowedWorldStillNeedsAnExplicitClickAndIsCheckedAgain() throws Exception {
        JsonNode clients = json.readTree("""
            [{"clientId":"a","worldId":"first","isOnline":false},
             {"clientId":"b","worldId":"other","worldTitle":"West","isOnline":true},
             {"clientId":"c","worldId":"hidden","isOnline":true}]
            """);
        when(command.core.getClients(shared)).thenAnswer(call -> command.servers.filter(shared, clients));
        command.show(event);
        assertEquals(Boolean.TRUE, event.getDeferredEphemeral());
        var menu = (StringSelectMenu) event.getCapturedComponents().getFirst().getComponents().getFirst();
        assertEquals(1, menu.getOptions().size());
        assertEquals("foundry02 / West", menu.getOptions().getFirst().getLabel());
        verifyNoInteractions(command.world);
        ((com.fasterxml.jackson.databind.node.ObjectNode) clients.get(1)).put("isOnline", false);
        var click = new TestBotSelectInteraction(menu.getCustomId(), List.of(menu.getOptions().getFirst().getValue()),
            "42", shared.guildId, false);
        command.pick(click);
        assertEquals("World unavailable", click.getCapturedEditedEmbeds().getFirst().getTitle());
        assertEquals("a", shared.clientId);
        verifyNoInteractions(command.world, command.sheets);
    }

    @Test
    void noOnlineWorldLeavesTheExistingChoiceAlone() {
        when(command.core.getClients(shared)).thenReturn(json.createArrayNode());
        command.show(event);
        assertEquals("No active worlds", event.getCapturedEmbeds().getFirst().getTitle());
        assertTrue(event.getCapturedComponents().isEmpty());
        verifyNoInteractions(command.world);
    }

    @Test
    void anUnavailableRelayLeavesTheChoiceAlone() {
        when(command.core.getClients(shared)).thenThrow(new RelayException("internal relay error"));
        command.show(event);
        assertEquals("Worlds not readable", event.getCapturedEmbeds().getFirst().getTitle());
        verifyNoInteractions(command.world);
    }

    @Test
    void aMenuFromAnotherCategoryIsRefusedBeforeReadingTheRelay() {
        var click = new TestBotSelectInteraction("switch-world:900/102:42", List.of("b"), "42", shared.guildId, false);
        command.pick(click);
        assertEquals("Invalid world menu", click.getCapturedEmbeds().getFirst().getTitle());
        verifyNoInteractions(command.core, command.world, command.sheets);
    }
}
