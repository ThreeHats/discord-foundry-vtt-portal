package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.interaction.TestBotButtonInteraction;
import io.github.threehats.portal.interaction.TestBotInteraction;
import io.github.threehats.portal.interaction.TestBotSelectInteraction;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.persistence.LinkMethod;
import io.github.threehats.portal.persistence.UserMapping;
import io.github.threehats.portal.persistence.UserMappingRepository;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.service.LinkVerificationService;
import io.github.threehats.portal.service.LinkVerificationService.FoundryUser;
import io.github.threehats.portal.service.LinkVerificationService.Outcome;
import io.github.threehats.portal.service.LinkVerificationService.PendingLink;
import io.github.threehats.portal.service.LinkVerificationService.Result;
import io.github.threehats.portal.service.LinkVerificationService.Start;
import net.dv8tion.jda.api.components.buttons.Button;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Proves that {@code /link} with no user shows the link, that Remove acts on the current world
 * only, and that the pairing button links the pairing member with no code and everyone else
 * with the code.
 */
class LinkCommandTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String GUILD = "900";
    private static final String USER = "111111111111111111";
    private static final String GM = "222222222222222222";

    private FoundryRelayClient relay;
    private UserMappingRepository links;
    private LinkVerificationService verification;
    private LinkCommand command;
    private io.github.threehats.portal.service.FoundryRoleCache roles;

    @BeforeEach
    void setUp() throws Exception {
        relay = mock(FoundryRelayClient.class);
        links = mock(UserMappingRepository.class);
        verification = mock(LinkVerificationService.class);
        GuildConfigRepository guilds = mock(GuildConfigRepository.class);
        GuildConfig guild = new GuildConfig();
        guild.guildId = GUILD;
        guild.clientId = "client-b";
        when(guilds.findByGuildId(GUILD)).thenReturn(Optional.of(guild));

        FoundryCoreClient core = new FoundryCoreClient();
        set(core, "client", relay);
        GuildContextService guildCtx = new GuildContextService();
        set(guildCtx, "guildConfigRepo", guilds);
        set(guildCtx, "userMappings", links);
        roles = mock(io.github.threehats.portal.service.FoundryRoleCache.class);
        when(roles.role(any(), any())).thenReturn(io.github.threehats.portal.service.FoundryRoleCache.Lookup.of(1));
        set(guildCtx, "roles", roles);
        command = new LinkCommand();
        set(command, "guildCtx", guildCtx);
        set(command, "guilds", guilds);
        set(command, "verification", verification);
        set(command, "userMappings", links);
        set(command, "core", core);
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static String fields(MessageEmbed embed) {
        StringBuilder sb = new StringBuilder();
        embed.getFields().forEach(f -> sb.append(f.getName()).append('=').append(f.getValue()).append('\n'));
        return sb.toString();
    }

    @Test
    void noUserShowsTheLinkAndARemoveButton() throws Exception {
        UserMapping mapping = new UserMapping();
        mapping.foundryUserId = "PlayerUser000001";
        mapping.foundryUserName = "Bea";
        mapping.verifiedAt = LocalDateTime.now();
        mapping.method = LinkMethod.GM;
        mapping.linkedBy = GM;
        when(links.findVerified(GUILD, "client-b", USER)).thenReturn(Optional.of(mapping));
        when(relay.getWithoutWorld(any(), eq("/clients"))).thenReturn(MAPPER.readTree(
            "{\"clients\":[{\"clientId\":\"client-b\",\"worldTitle\":\"Northreach\"}]}"));
        TestBotInteraction event = new TestBotInteraction("link", USER, GUILD, false, Map.of());

        command.handle(event);

        MessageEmbed embed = event.getCapturedEmbeds().get(0);
        String text = fields(embed);
        assertTrue(text.contains("Bea"), text);
        assertTrue(text.contains("Northreach"), text);
        assertTrue(text.contains("<@" + GM + ">"), text);
        Button remove = (Button) event.getCapturedComponents().get(0).getComponents().get(0);
        assertEquals(LinkCommand.REMOVE, remove.getCustomId());
        verifyNoInteractions(verification);
    }

    @Test
    void aLinkToAUserThatIsGoneSaysSoAndKeepsTheRemoveButton() throws Exception {
        UserMapping mapping = new UserMapping();
        mapping.foundryUserId = "PlayerUser000001";
        mapping.foundryUserName = "Bea";
        mapping.verifiedAt = LocalDateTime.now();
        when(links.findVerified(GUILD, "client-b", USER)).thenReturn(Optional.of(mapping));
        when(roles.role(any(), eq(mapping))).thenReturn(io.github.threehats.portal.service.FoundryRoleCache.Lookup.GONE);
        TestBotInteraction event = new TestBotInteraction("link", USER, GUILD, false, Map.of());

        command.handle(event);

        MessageEmbed embed = event.getCapturedEmbeds().get(0);
        assertEquals(io.github.threehats.portal.format.Texts.USER_GONE, embed.getDescription());
        assertTrue(fields(embed).contains("Bea"));
        Button remove = (Button) event.getCapturedComponents().get(0).getComponents().get(0);
        assertEquals(LinkCommand.REMOVE, remove.getCustomId());
    }

    @Test
    void noUserAndNoLinkSaysSo() {
        when(links.findVerified(anyString(), anyString(), anyString())).thenReturn(Optional.empty());
        TestBotInteraction event = new TestBotInteraction("link", USER, GUILD, false, Map.of());

        command.handle(event);

        assertEquals("No link", event.getCapturedEmbeds().get(0).getTitle());
        assertTrue(event.getCapturedComponents().isEmpty());
    }

    @Test
    void removeDeletesOnlyTheRowOfTheCurrentWorld() {
        when(links.unlink(GUILD, "client-b", USER)).thenReturn(true);
        TestBotButtonInteraction click = new TestBotButtonInteraction(LinkCommand.REMOVE, USER, GUILD, false);

        command.handleButton(click);

        verify(links).unlink(GUILD, "client-b", USER);
        verify(links, never()).unlink(eq(GUILD), eq("client-a"), anyString());
        assertEquals("Link removed", click.getCapturedEmbeds().get(0).getTitle());
    }

    @Test
    void aPairingLinkShowsItsMethod() {
        UserMapping mapping = new UserMapping();
        mapping.foundryUserId = "GmUser0000000001";
        mapping.foundryUserName = "Gamemaster";
        mapping.verifiedAt = LocalDateTime.now();
        mapping.method = LinkMethod.PAIRING;
        when(links.findVerified(GUILD, "client-b", USER)).thenReturn(Optional.of(mapping));
        TestBotInteraction event = new TestBotInteraction("link", USER, GUILD, false, Map.of());

        command.handle(event);

        assertTrue(fields(event.getCapturedEmbeds().get(0)).contains("Method=Linked at pairing"));
    }

    @Test
    void thePairButtonListsOnlyTheGmUsers() {
        when(verification.users(any())).thenReturn(List.of(
            new FoundryUser("PlayerUser000001", "Bea", 1),
            new FoundryUser("AssistUser000001", "Cal", 3),
            new FoundryUser("GmUser0000000001", "Gamemaster", 4)));
        TestBotButtonInteraction click = new TestBotButtonInteraction(LinkCommand.PAIR + GUILD, USER, GUILD, false);

        command.handlePair(click);

        StringSelectMenu select = (StringSelectMenu) click.getCapturedComponents().get(0).getComponents().get(0);
        assertEquals(LinkCommand.PICK + GUILD, select.getCustomId());
        assertEquals(List.of("Cal", "Gamemaster"),
            select.getOptions().stream().map(SelectOption::getLabel).toList());
    }

    @Test
    void aPickByThePairingMemberStoresThePairingLink() {
        when(verification.pairingLinkOpen(any(), eq(USER))).thenReturn(true);
        when(verification.pairingLink(any(), eq(USER), eq("GmUser0000000001")))
            .thenReturn(new Outcome(Result.LINKED, "linked"));
        TestBotSelectInteraction pick = new TestBotSelectInteraction(LinkCommand.PICK + GUILD,
            List.of("GmUser0000000001"), USER, GUILD, false);

        command.handlePick(pick);

        assertEquals("Linked", pick.getCapturedEmbeds().get(0).getTitle());
        verify(verification, never()).start(any(), anyString(), anyString(), anyString(), any());
    }

    @Test
    void aPickByAnotherMemberGetsTheCode() {
        FoundryUser gm = new FoundryUser("GmUser0000000001", "Gamemaster", 4);
        when(verification.findUser(any(), eq(gm.id()))).thenReturn(Optional.of(gm));
        PendingLink pending = new PendingLink(null, USER, gm.id(), gm.name(), "JBYYBR", "prompt", null);
        when(verification.start(any(), eq(USER), anyString(), anyString(), eq(gm)))
            .thenReturn(new Start(pending, null));
        TestBotSelectInteraction pick = new TestBotSelectInteraction(LinkCommand.PICK + GUILD,
            List.of(gm.id()), USER, GUILD, false);

        command.handlePick(pick);

        verify(verification, never()).pairingLink(any(), anyString(), anyString());
        assertEquals(LinkCommand.codeText("JBYYBR", "Gamemaster"),
            pick.getCapturedEmbeds().get(0).getDescription());
    }

    @Test
    void aPickFromAnotherGuildDoesNothing() {
        TestBotSelectInteraction pick = new TestBotSelectInteraction(LinkCommand.PICK + "777",
            List.of("GmUser0000000001"), USER, GUILD, false);

        command.handlePick(pick);

        assertTrue(pick.getCapturedEmbeds().isEmpty());
        verifyNoInteractions(verification);
    }

    @Test
    void theCodeTextSaysWhereTheCodeGoesAndWhy() {
        String text = LinkCommand.codeText("JBYYBR", "Gamemaster");

        assertEquals("Your code: `JBYYBR`\n\nIn Foundry, as **Gamemaster**, open the chat log. A card "
            + "from Discord asks for this code. Type it in the card. The code expires in 10 minutes. "
            + "Show it to nobody. The code proves that you control this Foundry user.", text);
    }
}
