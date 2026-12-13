package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.capability.CapabilityException;
import io.github.threehats.portal.interaction.AttachmentInput;
import io.github.threehats.portal.interaction.BotInteraction;
import io.github.threehats.portal.interaction.TestBotModalInteraction;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.service.LinkLookup;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CharacterArtTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String ACTOR = "Actor.0123456789abcdef";
    private static final String PLAYER = "PlayerUser000001";
    private static final String URL = "https://example.com/sam.webp";
    private static final QuickEdits.Caller GM = new QuickEdits.Caller("GmUser0000000001", true);
    private static final QuickEdits.Caller PLAYER_CALLER = new QuickEdits.Caller(PLAYER, false);
    private static final Map<String, Object> TOKEN_DATA = Map.of("texture", Map.of("src", URL));

    private final List<Map<String, Object>> sent = new ArrayList<>();
    private final QuickEdits.Write write = (uuid, data) -> {
        sent.add(data);
        return MAPPER.createObjectNode();
    };

    private static JsonNode doc(String ownership) {
        try {
            return MAPPER.readTree("{\"data\":{\"name\":\"Sam\",\"ownership\":" + ownership + "}}");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void apply(QuickEdits.Caller caller, QuickEdits.Read read, CharacterArt.Target target) {
        CharacterArt.apply(ACTOR, caller, read,
            () -> target.data(QuickEdits.imageSource(URL, List.of(), file -> null)), write);
    }

    @BeforeEach
    void clear() {
        sent.clear();
    }

    @Test
    void portraitSendsOnlyTheImage() {
        apply(GM, uuid -> null, CharacterArt.Target.PORTRAIT);

        assertEquals(List.of(Map.of("img", URL)), sent);
    }

    @Test
    void tokenSendsOnlyThePrototypeTokenTexture() {
        apply(GM, uuid -> null, CharacterArt.Target.TOKEN);

        assertEquals(List.of(Map.of("prototypeToken", TOKEN_DATA)), sent);
    }

    @Test
    void bothSendsTheImageAndTheTokenInOneUpdate() {
        apply(GM, uuid -> null, CharacterArt.Target.BOTH);

        assertEquals(List.of(Map.of("img", URL, "prototypeToken", TOKEN_DATA)), sent);
    }

    @Test
    void theOwnerCanSetArt() {
        apply(PLAYER_CALLER, uuid -> doc("{\"default\":0,\"" + PLAYER + "\":3}"), CharacterArt.Target.BOTH);

        assertEquals(1, sent.size());
    }

    @Test
    void aNonOwnerIsRefusedBeforeTheUploadAndTheCall() {
        List<AttachmentInput.Attachment> uploaded = new ArrayList<>();
        AttachmentInput.Attachment file = new AttachmentInput.Attachment(
            "https://cdn.discordapp.com/a/b/sam.png", "sam.png", "image/png", 10);

        CapabilityException refused = assertThrows(CapabilityException.class, () -> CharacterArt.apply(
            ACTOR, PLAYER_CALLER, uuid -> doc("{\"default\":0,\"" + PLAYER + "\":2}"),
            () -> CharacterArt.Target.PORTRAIT.data(QuickEdits.imageSource(null, List.of(file), f -> {
                uploaded.add(f);
                return MAPPER.createObjectNode().put("path", "discord-uploads/w/sam.png");
            })), write));

        assertTrue(refused.getMessage().contains("does not own"));
        assertTrue(uploaded.isEmpty());
        assertTrue(sent.isEmpty());
    }

    @Test
    void anUploadSetsTheUploadedPath() {
        AttachmentInput.Attachment file = new AttachmentInput.Attachment(
            "https://cdn.discordapp.com/a/b/sam.png", "sam.png", "image/png", 10);
        CharacterArt.apply(ACTOR, GM, uuid -> null, () -> CharacterArt.Target.TOKEN.data(QuickEdits.imageSource(
            null, List.of(file), f -> MAPPER.createObjectNode().put("path", "discord-uploads/w/sam.png"))), write);

        assertEquals(List.of(Map.of("prototypeToken", Map.of("texture", Map.of("src", "discord-uploads/w/sam.png")))),
            sent);
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @Test
    void theFormRefusesANonOwnerAndSendsNoUpdate() throws Exception {
        GuildConfig guild = new GuildConfig();
        guild.guildId = "900";
        guild.clientId = "client-a";
        GuildContextService guildCtx = mock(GuildContextService.class);
        LinkLookup links = mock(LinkLookup.class);
        FoundryRelayClient relay = mock(FoundryRelayClient.class);
        AttachmentInput attachments = mock(AttachmentInput.class);
        when(guildCtx.resolve(any(BotInteraction.class))).thenReturn(Optional.of(guild));
        when(guildCtx.isFoundryGm(any(BotInteraction.class))).thenReturn(false);
        when(links.require(eq(guild), any(BotInteraction.class))).thenReturn(Optional.of(PLAYER));
        when(relay.get(eq(guild), eq("/get"), any())).thenReturn(doc("{\"default\":0}"));

        CharacterArt art = new CharacterArt();
        set(art, "guildCtx", guildCtx);
        set(art, "links", links);
        set(art, "relay", relay);
        set(art, "attachments", attachments);

        TestBotModalInteraction event = new TestBotModalInteraction(CharacterArt.ID,
            Map.of(CharacterArt.TARGET_FIELD, "both", CharacterArt.URL_FIELD, URL),
            "111111111111111111", "900", false);

        art.handleModal(event, (g, e) -> ACTOR);

        List<String> shown = event.getCapturedEmbeds().stream().map(MessageEmbed::getDescription).toList();
        assertTrue(shown.stream().anyMatch(text -> text != null && text.contains("does not own")), "shown: " + shown);
        verify(attachments, never()).uploadToWorldFolder(any(), any(), anyString());
        verify(relay, never()).put(any(), anyString(), any(), any());
    }
}
