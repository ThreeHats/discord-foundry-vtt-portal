package io.github.threehats.portal.service;

import io.github.threehats.portal.capability.AccessLevel;
import io.github.threehats.portal.capability.CallerLink;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.Texts;
import io.github.threehats.portal.interaction.BotHook;
import io.github.threehats.portal.interaction.BotInteraction;
import io.github.threehats.portal.interaction.BotReplyAction;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.LinkMethod;
import io.github.threehats.portal.persistence.UserMapping;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GuildContextServiceTest {

    private final GuildContextService guildCtx = spy(new GuildContextService());

    /** A mock that runs {@link BotInteraction#replyPrivately}, so the test sees which path it takes. */
    private static BotInteraction interaction() {
        return mock(BotInteraction.class, CALLS_REAL_METHODS);
    }

    @Test
    @DisplayName("the GM refusal replies with a red card when the interaction has no answer yet")
    void refusesWithAReply() {
        BotInteraction event = interaction();
        BotReplyAction reply = mock(BotReplyAction.class, RETURNS_SELF);
        doReturn(false).when(event).isAcknowledged();
        doReturn(reply).when(event).reply(any(MessageEmbed.class));
        doReturn(false).when(guildCtx).isFoundryGm(any());

        assertFalse(guildCtx.requireFoundryGm(event, "Announce"));

        verify(event).reply(EmbedFactory.error("Not a GM", Texts.notGm("Announce")));
        verify(reply).setEphemeral(true);
        verify(event, never()).getHook();
    }

    @Test
    @DisplayName("the GM refusal sends the same red card through the hook after a defer")
    void refusesThroughTheHook() {
        BotInteraction event = interaction();
        BotHook hook = mock(BotHook.class);
        doReturn(true).when(event).isAcknowledged();
        doReturn(hook).when(event).getHook();
        doReturn(false).when(guildCtx).isFoundryGm(any());

        assertFalse(guildCtx.requireFoundryGm(event));

        verify(hook).sendEphemeral(EmbedFactory.error("Not a GM", Texts.notGm(null)));
        verify(event, never()).reply(any(MessageEmbed.class));
    }

    @Test
    @DisplayName("a GM passes with no answer")
    void passesAGm() {
        BotInteraction event = interaction();
        doReturn(true).when(guildCtx).isFoundryGm(any());

        assertTrue(guildCtx.requireFoundryGm(event, "Announce"));

        verify(event, never()).replyPrivately(any());
    }

    @Test
    @DisplayName("an unlink forgets the role of the Foundry user of the link")
    void unlinkDropsTheRole() throws Exception {
        io.github.threehats.portal.persistence.UserMappingRepository links =
            mock(io.github.threehats.portal.persistence.UserMappingRepository.class);
        FoundryRoleCache roles = mock(FoundryRoleCache.class);
        set("userMappings", links);
        set("roles", roles);
        io.github.threehats.portal.persistence.GuildConfig guild = new io.github.threehats.portal.persistence.GuildConfig();
        guild.guildId = "900";
        guild.clientId = "client-a";
        io.github.threehats.portal.persistence.UserMapping link = new io.github.threehats.portal.persistence.UserMapping();
        link.foundryUserId = "FoundryUser00001";
        when(links.findVerified("900", "client-a", "d1")).thenReturn(java.util.Optional.of(link));
        when(links.unlink("900", "client-a", "d1")).thenReturn(true);

        assertTrue(guildCtx.unlink(guild, "d1"));
        assertFalse(guildCtx.unlink(guild, "d2"));

        verify(links).unlink("900", "client-a", "d2");
        verify(roles).dropUser(guild, "FoundryUser00001");
        verify(roles, never()).dropGuild(any());
    }

    /** The link that {@link #linked} stored. */
    private UserMapping storedLink;

    /** A guild with a world, and a stored link of member d1 whose role lookup gives {@code role}. */
    private io.github.threehats.portal.persistence.GuildConfig linked(FoundryRoleCache.Lookup role) throws Exception {
        io.github.threehats.portal.persistence.GuildConfigRepository guilds =
            mock(io.github.threehats.portal.persistence.GuildConfigRepository.class);
        io.github.threehats.portal.persistence.UserMappingRepository links =
            mock(io.github.threehats.portal.persistence.UserMappingRepository.class);
        FoundryRoleCache roles = mock(FoundryRoleCache.class);
        set("guildConfigRepo", guilds);
        set("userMappings", links);
        set("roles", roles);
        io.github.threehats.portal.persistence.GuildConfig guild = new io.github.threehats.portal.persistence.GuildConfig();
        guild.guildId = "900";
        guild.clientId = "client-a";
        io.github.threehats.portal.persistence.UserMapping link = new io.github.threehats.portal.persistence.UserMapping();
        link.foundryUserId = "FoundryUser00001";
        storedLink = link;
        when(guilds.findByGuildId("900")).thenReturn(java.util.Optional.of(guild));
        when(links.findVerified("900", "client-a", "d1")).thenReturn(java.util.Optional.of(link));
        when(roles.role(guild, link)).thenReturn(role);
        when(roles.cachedRole(guild, link)).thenReturn(role);
        return guild;
    }

    private static BotInteraction memberOfGuild900(String discordUserId) {
        BotInteraction event = mock(BotInteraction.class);
        io.github.threehats.portal.interaction.BotMember member = mock(io.github.threehats.portal.interaction.BotMember.class);
        when(member.getId()).thenReturn(discordUserId);
        when(event.getMember()).thenReturn(member);
        when(event.getGuild()).thenReturn(() -> "900");
        return event;
    }

    @Test
    @DisplayName("a link to a Foundry user that is gone says so, and a member with no link gets the link step")
    void aLinkToAUserThatIsGoneSaysSo() throws Exception {
        io.github.threehats.portal.persistence.GuildConfig guild = linked(FoundryRoleCache.Lookup.GONE);

        assertTrue(guildCtx.linkedUserGone(guild, "d1", true));
        assertFalse(guildCtx.linkedUserGone(guild, "d2", true));
        assertTrue(guildCtx.firstMissingStep(memberOfGuild900("d1")).filter(Texts.USER_GONE::equals).isPresent());
        assertTrue(guildCtx.firstMissingStep(memberOfGuild900("d2")).filter(Texts.NO_LINK::equals).isPresent());

        LinkLookup lookup = new LinkLookup();
        lookup.guildCtx = guildCtx;
        BotInteraction event = memberOfGuild900("d1");
        assertTrue(lookup.require(guild, event).isEmpty());
        verify(event).replyPrivately(EmbedFactory.error("No link", Texts.USER_GONE));
    }

    @Test
    @DisplayName("a code link with a role that the bot cannot read keeps the player level, and a GM control says why it cannot run")
    void aCodeLinkWithAnUnknownRoleKeepsThePlayerLevel() throws Exception {
        GuildConfig guild = linked(FoundryRoleCache.Lookup.UNKNOWN);
        storedLink.method = LinkMethod.CODE;
        storedLink.foundryRole = (short) 4;

        CallerLink link = guildCtx.callerLink(guild, "d1", true).orElseThrow();
        assertTrue(link.valid());
        assertEquals(AccessLevel.PLAYER, link.access());
        assertTrue(guildCtx.firstMissingStep(memberOfGuild900("d1")).isEmpty());
        assertFalse(guildCtx.isFoundryGm(memberOfGuild900("d1")));

        BotInteraction event = memberOfGuild900("d1");
        assertFalse(guildCtx.requireFoundryGm(event, "Announce"));
        verify(event).replyPrivately(EmbedFactory.error("Role not known", Texts.roleUnknown("Announce")));
    }

    @Test
    @DisplayName("a player with a known role gets the GM text for a GM control")
    void aPlayerGetsTheGmText() throws Exception {
        linked(FoundryRoleCache.Lookup.of(1));
        storedLink.method = LinkMethod.CODE;

        BotInteraction event = memberOfGuild900("d1");
        assertFalse(guildCtx.requireFoundryGm(event, "Announce"));
        verify(event).replyPrivately(EmbedFactory.error("Not a GM", Texts.notGm("Announce")));
    }

    @Test
    @DisplayName("a role that the bot cannot read is not a user that is gone")
    void anUnknownRoleIsNotAUserThatIsGone() throws Exception {
        GuildConfig guild = linked(FoundryRoleCache.Lookup.UNKNOWN);
        storedLink.method = LinkMethod.GM;

        assertFalse(guildCtx.linkedUserGone(guild, "d1", false));
        assertTrue(guildCtx.firstMissingStep(memberOfGuild900("d1"))
            .filter(Texts.roleUnknown(null)::equals).isPresent());
    }

    private void set(String name, Object value) throws Exception {
        java.lang.reflect.Field field = GuildContextService.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(guildCtx, value);
    }
}
