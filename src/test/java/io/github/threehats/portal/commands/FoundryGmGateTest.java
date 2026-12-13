package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.interaction.TestBotButtonInteraction;
import io.github.threehats.portal.interaction.TestBotInteraction;
import io.github.threehats.portal.interaction.TestBotSelectInteraction;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.persistence.UserMapping;
import io.github.threehats.portal.persistence.UserMappingRepository;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.service.FoundryRoleCache;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.service.LinkVerificationService;
import io.github.threehats.portal.service.LinkVerificationService.FoundryUser;
import io.github.threehats.portal.service.LinkVerificationService.Outcome;
import io.github.threehats.portal.service.LinkVerificationService.Result;
import net.dv8tion.jda.api.components.selections.SelectOption;
import net.dv8tion.jda.api.components.selections.StringSelectMenu;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Proves that Manage Server does not give the GM controls: only a link to a Foundry GM does.
 * Also proves that a GM link goes only to a Player or a Trusted Player.
 */
class FoundryGmGateTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String GUILD = "900";
    private static final String USER = "111111111111111111";
    private static final String FOUNDRY_USER = "FoundryUser00001";
    private static final String REFUSAL = "Assistant GM or Game Master";
    private static final String MEMBER = "333333333333333333";
    private static final String PLAYER = "PlayerUser000001";

    private FoundryRelayClient relay;
    private UserMappingRepository links;
    private GuildContextService guildCtx;
    private GuildConfigRepository guilds;
    private GuildConfig guild;
    private LinkVerificationService verification;

    @BeforeEach
    void setUp() throws Exception {
        relay = mock(FoundryRelayClient.class);
        links = mock(UserMappingRepository.class);
        verification = mock(LinkVerificationService.class);
        guilds = mock(GuildConfigRepository.class);
        guild = new GuildConfig();
        guild.guildId = GUILD;
        guild.clientId = "client-a";
        when(guilds.findByGuildId(GUILD)).thenReturn(Optional.of(guild));

        FoundryCoreClient core = new FoundryCoreClient();
        set(core, "client", relay);
        FoundryRoleCache roles = new FoundryRoleCache();
        set(roles, "core", core);
        set(roles, "executor", (Executor) Runnable::run);
        guildCtx = new GuildContextService();
        set(guildCtx, "guildConfigRepo", guilds);
        set(guildCtx, "userMappings", links);
        set(guildCtx, "roles", roles);
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private void codeLinkWithRole(int role) throws Exception {
        UserMapping mapping = new UserMapping();
        mapping.guildId = GUILD;
        mapping.clientId = "client-a";
        mapping.discordUserId = USER;
        mapping.foundryUserId = FOUNDRY_USER;
        mapping.verifiedAt = LocalDateTime.now();
        when(links.findVerified(GUILD, "client-a", USER)).thenReturn(Optional.of(mapping));
        when(relay.get(any(), eq("/user"), any(), any())).thenReturn(
            MAPPER.readTree("{\"data\":{\"_id\":\"" + FOUNDRY_USER + "\",\"role\":" + role + "}}"));
    }

    private SettingsHub settings() throws Exception {
        SettingsHub hub = new SettingsHub();
        set(hub, "guildCtx", guildCtx);
        set(hub, "guildConfigRepo", guilds);
        set(hub, "userMappingRepo", links);
        set(hub, "verification", verification);
        return hub;
    }

    @Test
    void aServerAdminLinkedToAPlayerIsRefusedUnlink() throws Exception {
        codeLinkWithRole(1);
        TestBotButtonInteraction button =
            new TestBotButtonInteraction("settings:punlink:" + MEMBER, USER, GUILD, true);

        settings().handleButton(button);

        assertEquals(1, button.getCapturedEmbeds().size(), "Manage Server with a role 1 link must not reach Unlink");
        assertEquals("Not a GM", button.getCapturedEmbeds().get(0).getTitle());
        assertTrue(button.getCapturedEmbeds().get(0).getDescription().contains(REFUSAL));
        verify(links, never()).unlink(any(), any(), any());
    }

    @Test
    void aLinkToAFoundryGmReachesUnlink() throws Exception {
        codeLinkWithRole(4);
        when(links.unlink(GUILD, "client-a", MEMBER)).thenReturn(true);
        TestBotButtonInteraction button =
            new TestBotButtonInteraction("settings:punlink:" + MEMBER, USER, GUILD, false);

        settings().handleButton(button);

        verify(links).unlink(GUILD, "client-a", MEMBER);
        assertEquals("<@" + MEMBER + "> is no longer linked.",
            button.getCapturedEmbeds().get(0).getDescription());
    }

    @Test
    void unlinkOnAMemberWithNoLinkAnswersNoLink() throws Exception {
        codeLinkWithRole(4);
        TestBotButtonInteraction button =
            new TestBotButtonInteraction("settings:punlink:" + MEMBER, USER, GUILD, false);

        settings().handleButton(button);

        assertEquals("No link", button.getCapturedEmbeds().get(0).getTitle());
        assertEquals("<@" + MEMBER + "> was not linked.", button.getCapturedEmbeds().get(0).getDescription());
    }

    @Test
    void aServerAdminWhoIsNotAFoundryGmCannotMakeAGmLink() throws Exception {
        codeLinkWithRole(1);
        TestBotButtonInteraction button =
            new TestBotButtonInteraction("settings:plink:" + MEMBER, USER, GUILD, true);
        TestBotSelectInteraction select = new TestBotSelectInteraction(
            SettingsHub.LINK_USER + MEMBER, List.of(PLAYER), USER, GUILD, true);

        settings().handleButton(button);
        settings().handleSelect(select);

        assertTrue(button.getCapturedEmbeds().stream().map(MessageEmbed::getDescription).anyMatch(m -> m.contains(REFUSAL)));
        assertTrue(select.getCapturedEmbeds().stream().map(MessageEmbed::getDescription).anyMatch(m -> m.contains(REFUSAL)));
        verifyNoInteractions(verification);
    }

    @Test
    void theFoundryUserPickerListsOnlyPlayers() throws Exception {
        codeLinkWithRole(4);
        when(verification.users(guild)).thenReturn(List.of(
            new FoundryUser("NoRole0000000001", "Nobody", 0),
            new FoundryUser(PLAYER, "Bea", 1),
            new FoundryUser("Trusted000000001", "Al", 2),
            new FoundryUser("Assistant0000001", "Ari", 3),
            new FoundryUser("Gamemaster000001", "Gm", 4)));
        TestBotButtonInteraction button =
            new TestBotButtonInteraction("settings:plink:" + MEMBER, USER, GUILD, false);

        settings().handleButton(button);

        StringSelectMenu menu = (StringSelectMenu) button.getCapturedComponents().get(0).getComponents().get(0);
        assertEquals(SettingsHub.LINK_USER + MEMBER, menu.getCustomId());
        assertEquals(List.of("Trusted000000001", PLAYER),
            menu.getOptions().stream().map(SelectOption::getValue).toList());
    }

    @Test
    void aGmLinkSavesWithTheGmAsLinkedBy() throws Exception {
        codeLinkWithRole(4);
        when(verification.gmLink(guild, MEMBER, PLAYER, USER))
            .thenReturn(new Outcome(Result.LINKED, "linked"));
        TestBotSelectInteraction select = new TestBotSelectInteraction(
            SettingsHub.LINK_USER + MEMBER, List.of(PLAYER), USER, GUILD, false);

        settings().handleSelect(select);

        verify(verification).gmLink(guild, MEMBER, PLAYER, USER);
        assertTrue(select.getCapturedEmbeds().stream().anyMatch(e -> "Linked".equals(e.getTitle())));
    }

    @Test
    void aGmLinkIsSavedForTheGuildRowOfBeforeTheGmTest() throws Exception {
        codeLinkWithRole(4);
        GuildConfig afterPairing = new GuildConfig();
        afterPairing.guildId = GUILD;
        afterPairing.clientId = "client-a";
        // The first read is of the hub. Each later read gives the row of a pairing that ended after it.
        when(guilds.findByGuildId(GUILD)).thenReturn(Optional.of(guild), Optional.of(afterPairing));
        when(verification.gmLink(any(), any(), any(), any())).thenReturn(new Outcome(Result.GUILD_CHANGED, "changed"));
        TestBotSelectInteraction select = new TestBotSelectInteraction(
            SettingsHub.LINK_USER + MEMBER, List.of(PLAYER), USER, GUILD, false);

        settings().handleSelect(select);

        verify(verification).gmLink(org.mockito.ArgumentMatchers.same(guild), eq(MEMBER), eq(PLAYER), eq(USER));
    }

    @Test
    void aServerAdminWhoIsNotAFoundryGmIsRefusedManagePlayers() throws Exception {
        codeLinkWithRole(1);
        TestBotInteraction event = new TestBotInteraction("settings", USER, GUILD, true, Map.of());

        assertTrue(settings().runLocal(event, SettingsHub.PLAYERS));

        assertTrue(event.getCapturedEmbeds().stream().map(MessageEmbed::getDescription).anyMatch(m -> m.contains(REFUSAL)),
            "Manage players needs a Foundry GM, not Manage Server");
    }
}
