package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.format.Texts;
import io.github.threehats.portal.interaction.TestBotInteraction;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.persistence.UserMapping;
import io.github.threehats.portal.persistence.UserMappingRepository;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.service.FoundryRoleCache;
import io.github.threehats.portal.service.GuildContextService;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Proves that {@code /help} names the first missing step for each state of the server and the user. */
class HelpCommandsTest {

    private static final String GUILD = "900";
    private static final String USER = "111111111111111111";
    private static final String FOUNDRY_USER = "FoundryUser00001";

    private GuildConfigRepository guilds;
    private UserMappingRepository links;
    private FoundryRelayClient relay;
    private HelpCommands help;

    @BeforeEach
    void setUp() throws Exception {
        guilds = mock(GuildConfigRepository.class);
        links = mock(UserMappingRepository.class);
        relay = mock(FoundryRelayClient.class);
        FoundryCoreClient core = new FoundryCoreClient();
        set(core, "client", relay);
        FoundryRoleCache roles = new FoundryRoleCache();
        set(roles, "core", core);
        set(roles, "executor", (Executor) Runnable::run);
        GuildContextService guildCtx = new GuildContextService();
        set(guildCtx, "guildConfigRepo", guilds);
        set(guildCtx, "userMappings", links);
        set(guildCtx, "roles", roles);
        help = new HelpCommands();
        set(help, "guildCtx", guildCtx);
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private void guild(String clientId) {
        GuildConfig guild = new GuildConfig();
        guild.guildId = GUILD;
        guild.clientId = clientId;
        when(guilds.findByGuildId(GUILD)).thenReturn(Optional.of(guild));
    }

    private void link() throws Exception {
        UserMapping mapping = new UserMapping();
        mapping.guildId = GUILD;
        mapping.clientId = "client-a";
        mapping.discordUserId = USER;
        mapping.foundryUserId = FOUNDRY_USER;
        mapping.verifiedAt = LocalDateTime.now();
        when(links.findVerified(GUILD, "client-a", USER)).thenReturn(Optional.of(mapping));
        when(relay.get(any(), eq("/user"), any(), any())).thenReturn(new ObjectMapper().readTree(
            "{\"data\":{\"_id\":\"" + FOUNDRY_USER + "\",\"role\":1}}"));
    }

    private MessageEmbed run(boolean serverAdmin) {
        TestBotInteraction event = new TestBotInteraction("help", USER, GUILD, serverAdmin, null);
        help.handle(event);
        assertEquals(Boolean.TRUE, event.getDeferredEphemeral());
        List<MessageEmbed> embeds = event.getCapturedEmbeds();
        assertEquals(1, embeds.size());
        assertEquals(HelpCommands.TITLE, embeds.get(0).getTitle());
        return embeds.get(0);
    }

    private static List<String> fieldNames(MessageEmbed embed) {
        return embed.getFields().stream().map(MessageEmbed.Field::getName).toList();
    }

    @Test
    void aServerWithNoRelayTellsTheAdminToConnect() {
        MessageEmbed embed = run(true);
        assertEquals(Texts.NO_RELAY, embed.getDescription());
        assertEquals(List.of("Icons"), fieldNames(embed));
    }

    @Test
    void aServerWithNoRelayTellsAMemberToAskAnAdmin() {
        MessageEmbed embed = run(false);
        assertEquals(Texts.NO_RELAY_ASK_ADMIN, embed.getDescription());
        assertEquals(List.of("Icons"), fieldNames(embed));
    }

    @Test
    void aServerWithNoWorldSaysSo() {
        guild("");
        assertEquals(Texts.NO_WORLD, run(false).getDescription());
    }

    @Test
    void aMemberWithNoLinkReadsTheLinkStepFirst() {
        guild("client-a");
        MessageEmbed embed = run(false);
        assertTrue(embed.getDescription().startsWith("**" + HelpCommands.LINK_FIRST + "**"));
        assertTrue(fieldNames(embed).contains("/sheet"));
    }

    @Test
    void aLinkedMemberReadsTheCommandList() throws Exception {
        guild("client-a");
        link();
        MessageEmbed embed = run(false);
        assertEquals(HelpCommands.INTRO, embed.getDescription());
        List<String> names = fieldNames(embed);
        assertEquals(HelpCommands.COMMANDS.size() + 1, names.size());
        assertEquals("/link", names.get(0));
        assertEquals("Icons", names.get(names.size() - 1));
    }

    @Test
    void theUserTextHasNoBotVocabulary() {
        for (HelpCommands.Line line : HelpCommands.COMMANDS) {
            String text = line.text().toLowerCase();
            assertFalse(text.contains("hub") || text.contains("panel"), line.command());
        }
        assertFalse(HelpCommands.INTRO.toLowerCase().contains("panel"));
    }
}
