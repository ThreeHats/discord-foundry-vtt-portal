package io.github.threehats.portal.commands;

import io.github.threehats.portal.capability.generated.GeneratedCapabilities;
import io.github.threehats.portal.commands.SettingsHub.Status;
import io.github.threehats.portal.commands.SettingsHub.World;
import io.github.threehats.portal.interaction.ComponentView;
import io.github.threehats.portal.persistence.GuildConfig;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.components.utils.ComponentIterator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The {@code /settings} panel is the status: each reader sees the state and the controls of their level. */
class SettingsPanelTest {

    private static GuildConfig paired() {
        GuildConfig guild = new GuildConfig();
        guild.guildId = "900";
        guild.relayUrl = "https://relay.example.com";
        guild.clientId = "client-a";
        guild.rollChannelId = "700";
        guild.sseEnabled = true;
        guild.hpAlertPercent = 30;
        return guild;
    }

    private static List<Button> buttons(ComponentView view) {
        return ComponentIterator.createStream(view.components())
            .filter(Button.class::isInstance).map(Button.class::cast).toList();
    }

    private static List<String> ids(ComponentView view) {
        return buttons(view).stream().map(Button::getCustomId).toList();
    }

    @Test
    void aFreshCategoryNamesTheWorldSlotBeingConfigured() {
        ComponentView view = SettingsHub.panel(null, true, false, "101");
        assertTrue(view.toPlainText().contains("World settings for <#101>"));
        assertTrue(view.toPlainText().contains("This category is not connected"));
        assertEquals(List.of(SettingsHub.CONNECT), ids(view));
    }

    @Test
    @DisplayName("a server with no relay row shows one line and Connect to relay alone")
    void aFreshServerGetsOneButton() {
        ComponentView view = SettingsHub.panel(null, true, false);

        assertEquals(List.of(SettingsHub.CONNECT), ids(view));
        assertTrue(view.toPlainText().contains("This server is not connected to a Foundry world yet."));
    }

    @Test
    @DisplayName("a Foundry GM with no Manage Server permission gets Manage players alone")
    void aGmGetsManagePlayers() {
        ComponentView view = SettingsHub.panel(null, false, true);

        assertEquals(List.of(SettingsHub.PLAYERS), ids(view));
        assertTrue(view.toPlainText().contains("Manage the players of this world."));
    }

    @Test
    @DisplayName("a server admin reads the whole status with no click")
    void anAdminReadsTheStatus() {
        Status status = new Status(paired(), new World("Lost Mine", true), 42L, 3);

        String text = SettingsHub.panel(status, true, false).toPlainText();

        assertTrue(text.contains("Relay: `https://relay.example.com` · World: **Lost Mine** (`client-a`)"), text);
        assertTrue(text.contains("Relay round trip: 42 ms"), text);
        assertTrue(text.contains("Rolls: <#700>"), text);
        assertTrue(text.contains("Foundry chat: Not set"), text);
        assertTrue(text.contains("Character sheets: Not set"), text);
        assertTrue(text.contains("Streaming: on · Whisper sync: off · HP alert: 30%"), text);
        assertTrue(text.contains("Linked members: 3"), text);
        assertTrue(text.contains("Built for relay " + GeneratedCapabilities.SPEC_VERSION), text);
    }

    @Test
    @DisplayName("a relay that does not answer and a world that is offline say so")
    void failedReadsSaySo() {
        String offline = SettingsHub.statusText(new Status(paired(), new World("Lost Mine", false), null, 0));
        assertTrue(offline.contains("**Lost Mine** (`client-a`), offline"), offline);
        assertTrue(offline.contains("Relay round trip: no answer"), offline);

        String unknown = SettingsHub.statusText(new Status(paired(), null, 5L, 0));
        assertTrue(unknown.contains("World: `client-a`"), unknown);

        GuildConfig noWorld = paired();
        noWorld.clientId = null;
        noWorld.hpAlertPercent = 0;
        String none = SettingsHub.statusText(new Status(noWorld, null, 5L, 0));
        assertTrue(none.contains("World: none chosen"), none);
        assertTrue(none.contains("HP alert: off"), none);
    }

    @Test
    @DisplayName("the admin buttons follow the setup order, and each switch shows its state")
    void adminButtons() {
        Status status = new Status(paired(), null, 42L, 0);

        ComponentView admin = SettingsHub.panel(status, true, false);
        assertEquals(List.of(SettingsHub.CONNECT, SettingsHub.WORLD, SettingsHub.CHANNELS,
            SettingsHub.STREAMING, SettingsHub.WHISPER_SYNC, SettingsHub.HP_ALERT), ids(admin));
        List<String> labels = buttons(admin).stream().map(Button::getLabel).toList();
        assertTrue(labels.contains("Streaming: on"), labels.toString());
        assertTrue(labels.contains("Whisper sync: off"), labels.toString());

        assertTrue(ids(SettingsHub.panel(status, true, true)).contains(SettingsHub.PLAYERS));
        assertFalse(ids(admin).contains(SettingsHub.PLAYERS));
    }

    @Test
    @DisplayName("every button of the panel is a declared control, thus /do reaches the same action")
    void everyButtonIsAControl() {
        ComponentView view = SettingsHub.panel(new Status(paired(), null, 1L, 0), true, true);
        List<String> declared = SettingsHub.ACTIONS.stream().map(action -> action.id()).toList();
        for (String id : ids(view)) {
            assertTrue(declared.contains(id), id + " is not a declared control");
        }
        assertEquals(declared.size(), ids(view).size());
    }
}
