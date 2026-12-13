package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.capability.CapabilityException;
import io.github.threehats.portal.interaction.AttachmentInput;
import io.github.threehats.portal.interaction.BotInteraction;
import io.github.threehats.portal.interaction.TestBotModalInteraction;
import io.github.threehats.portal.menu.LocalAction;
import io.github.threehats.portal.menu.MenuContext;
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
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class QuickEditsTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String ACTOR = "Actor.0123456789abcdef";
    private static final String SCENE = "Scene.0123456789abcdef";
    private static final String PLAYER = "PlayerUser000001";
    private static final String OTHER = "OtherUser0000001";
    private static final QuickEdits.Caller GM = new QuickEdits.Caller("GmUser0000000001", true);
    private static final QuickEdits.Caller PLAYER_CALLER = new QuickEdits.Caller(PLAYER, false);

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

    private static QuickEdits.Read ownedBy(String ownership) {
        return uuid -> doc(ownership);
    }

    @BeforeEach
    void clear() {
        sent.clear();
    }

    @Test
    void renameSendsOnlyTheName() {
        QuickEdits.edit(ACTOR, GM, uuid -> null, () -> QuickEdits.renameData(" Sam the Brave "), write);

        assertEquals(List.of(Map.of("name", "Sam the Brave")), sent);
    }

    @Test
    void setImageSendsOnlyTheImageField() {
        String url = "https://example.com/sam.webp";
        QuickEdits.edit(ACTOR, GM, uuid -> null,
            () -> QuickEdits.DocType.ACTOR.imageData(QuickEdits.imageSource(url, List.of(), file -> null)), write);
        QuickEdits.edit(SCENE, GM, uuid -> null,
            () -> QuickEdits.DocType.SCENE.imageData(QuickEdits.imageSource(url, List.of(), file -> null)), write);

        assertEquals(List.of(Map.of("img", url), Map.of("background", Map.of("src", url))), sent);
    }

    @Test
    void setImageSendsTheUploadedPath() {
        AttachmentInput.Attachment file = new AttachmentInput.Attachment(
            "https://cdn.discordapp.com/a/b/sam.png", "sam.png", "image/png", 10);
        QuickEdits.edit(ACTOR, GM, uuid -> null, () -> QuickEdits.DocType.ACTOR.imageData(
            QuickEdits.imageSource(null, List.of(file),
                f -> MAPPER.createObjectNode().put("path", "discord-uploads/w/sam.png"))), write);

        assertEquals(List.of(Map.of("img", "discord-uploads/w/sam.png")), sent);
    }

    @Test
    void setOwnershipSendsOnlyTheOwnership() {
        QuickEdits.edit(ACTOR, GM, uuid -> null,
            () -> QuickEdits.ownershipData(PLAYER, QuickEdits.Level.OBSERVER), write);

        assertEquals(List.of(Map.of("ownership", Map.of(PLAYER, 2))), sent);
    }

    @Test
    void aPlayerWithoutOwnershipIsRefusedBeforeTheCall() {
        CapabilityException refused = assertThrows(CapabilityException.class, () -> QuickEdits.edit(
            ACTOR, PLAYER_CALLER, ownedBy("{\"default\":0,\"" + PLAYER + "\":2}"),
            () -> QuickEdits.renameData("Mine now"), write));

        assertTrue(refused.getMessage().contains("does not own"));
        assertTrue(sent.isEmpty());
    }

    @Test
    void anUnreadableDocumentIsRefusedBeforeTheCall() {
        assertThrows(CapabilityException.class, () -> QuickEdits.edit(ACTOR, PLAYER_CALLER,
            uuid -> { throw new IllegalStateException("not visible"); },
            () -> QuickEdits.renameData("Mine now"), write));

        assertTrue(sent.isEmpty());
    }

    @Test
    void theOwnerCanRename() {
        QuickEdits.edit(ACTOR, PLAYER_CALLER, ownedBy("{\"default\":0,\"" + PLAYER + "\":3}"),
            () -> QuickEdits.renameData("Sam"), write);
        QuickEdits.edit(ACTOR, PLAYER_CALLER, ownedBy("{\"default\":3,\"" + OTHER + "\":0}"),
            () -> QuickEdits.renameData("Sam"), write);

        assertEquals(2, sent.size());
    }

    @Test
    void theUserEntryComesBeforeTheDefault() {
        assertFalse(QuickEdits.owns(doc("{\"default\":3,\"" + PLAYER + "\":0}"), PLAYER));
        assertFalse(QuickEdits.owns(doc("{}"), PLAYER));
    }

    @Test
    void aPlayerCannotSeeSetOwnership() {
        MenuContext player = new MenuContext("g", "u", PLAYER, false, null, Set.of());
        MenuContext gm = new MenuContext("g", "u", PLAYER, true, null, Set.of());
        LocalAction owner = QuickEdits.Op.OWNER.action;

        assertFalse(owner.visibleTo(player));
        assertTrue(owner.visibleTo(gm));
        assertTrue(QuickEdits.Op.RENAME.action.visibleTo(player));
        assertTrue(QuickEdits.Op.IMAGE.action.visibleTo(player));
    }

    @Test
    void theImageFormTakesOneSource() {
        AttachmentInput.Attachment file = new AttachmentInput.Attachment("u", "f.png", "image/png", 1);
        assertThrows(CapabilityException.class, () -> QuickEdits.imageSource(null, List.of(), f -> null));
        assertThrows(CapabilityException.class,
            () -> QuickEdits.imageSource("https://example.com/a.png", List.of(file), f -> null));
        assertThrows(CapabilityException.class, () -> QuickEdits.imageSource("javascript:alert(1)", List.of(), f -> null));
        assertThrows(CapabilityException.class, () -> QuickEdits.imageSource("worlds/a.png", List.of(), f -> null));
    }

    @Test
    void noQuickEditOffersATypeWhoseWriteNeedsAScopeThatTheKeyLacks() {
        // The module wants macro:write for each write to a Macro. The key request does not ask for it.
        assertFalse(io.github.threehats.portal.service.KeyRequestPoller.REQUIRED_SCOPES.contains("macro:write"));
        List<String> all = List.of("Actor", "Item", "JournalEntry", "Scene", "RollTable", "Playlist");
        assertEquals(all, QuickEdits.Op.RENAME.types().stream().map(t -> t.name).toList());
        assertEquals(all, QuickEdits.Op.OWNER.types().stream().map(t -> t.name).toList());
        assertEquals(List.of("Actor", "Item", "Scene", "RollTable"),
            QuickEdits.Op.IMAGE.types().stream().map(t -> t.name).toList());
        assertTrue(QuickEdits.DocType.ofUuid("Macro.0123456789abcdef").isEmpty());
    }

    @Test
    void onlyWorldDocumentsOfTheSixTypesPass() {
        assertEquals(Optional.of(QuickEdits.DocType.TABLE), QuickEdits.DocType.ofUuid("RollTable.0123456789abcdef"));
        assertTrue(QuickEdits.DocType.ofUuid("User.0123456789abcdef").isEmpty());
        assertTrue(QuickEdits.DocType.ofUuid("Actor.0123456789abcdef.Item.0123456789abcdef").isEmpty());
        assertTrue(QuickEdits.DocType.ofUuid("Compendium.dnd5e.items.Item.0123456789abcdef").isEmpty());
        assertFalse(QuickEdits.Op.IMAGE.types().contains(QuickEdits.DocType.JOURNAL));
        assertFalse(QuickEdits.Op.IMAGE.types().contains(QuickEdits.DocType.PLAYLIST));
    }

    @Test
    void aPlayerSearchAsksForOwnedDocumentsOnly() {
        Map<String, String> player = QuickEdits.searchQuery(QuickEdits.DocType.ITEM, " sword ", PLAYER, false);
        Map<String, String> gm = QuickEdits.searchQuery(QuickEdits.DocType.ITEM, "", PLAYER, true);

        assertEquals(PLAYER, player.get("ownedByUserId"));
        assertEquals("sword", player.get("query"));
        assertEquals("Item", player.get("filter"));
        assertFalse(gm.containsKey("ownedByUserId"));
        assertFalse(gm.containsKey("query"));
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @Test
    void aFormForAnUnknownDocumentSaysSoInTheTitle() throws Exception {
        GuildContextService guildCtx = mock(GuildContextService.class);
        when(guildCtx.resolve(any(BotInteraction.class))).thenReturn(Optional.of(new GuildConfig()));
        FoundryRelayClient relay = mock(FoundryRelayClient.class);
        QuickEdits edits = new QuickEdits();
        set(edits, "guildCtx", guildCtx);
        set(edits, "relay", relay);
        TestBotModalInteraction event = new TestBotModalInteraction(
            QuickEdits.EDIT + "rename:Cards.0123456789abcdef", Map.of("name", "Sam"), "111111111111111111", "900", false);

        edits.handleModal(event);

        assertEquals("Unknown document", event.getCapturedEmbeds().get(0).getTitle());
        verify(relay, never()).put(any(), anyString(), any(), any());
    }

    @Test
    void aRefusedPlayerUploadGivesThePermissionMessageAndNoUpdate() throws Exception {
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
        when(relay.get(eq(guild), eq("/get"), any())).thenReturn(doc("{\"" + PLAYER + "\":3}"));
        String permission = "Your Foundry user does not have the \"Upload Files\" permission. Ask the GM to give "
            + "you that permission, or give an image URL in place of a file.";
        when(attachments.uploadToWorldFolder(eq(guild), any(AttachmentInput.Attachment.class), anyString()))
            .thenThrow(new CapabilityException(CapabilityException.Kind.PERMISSION, permission));

        QuickEdits edits = new QuickEdits();
        set(edits, "guildCtx", guildCtx);
        set(edits, "links", links);
        set(edits, "relay", relay);
        set(edits, "attachments", attachments);

        AttachmentInput.Attachment file = new AttachmentInput.Attachment(
            "https://cdn.discordapp.com/a/b/sam.png", "sam.png", "image/png", 10);
        TestBotModalInteraction event = new TestBotModalInteraction(
            QuickEdits.EDIT + "image:" + ACTOR, Map.of(), "111111111111111111", "900", false) {
            @Override
            public List<AttachmentInput.Attachment> getAttachments(String fieldId) {
                return QuickEdits.FILE_FIELD.equals(fieldId) ? List.of(file) : List.of();
            }
        };

        edits.handleModal(event);

        List<String> shown = event.getCapturedEmbeds().stream().map(MessageEmbed::getDescription).toList();
        assertTrue(shown.stream().anyMatch(text -> text != null && text.contains("\"Upload Files\" permission")),
            "shown: " + shown);
        verify(relay, never()).put(any(), anyString(), any(), any());
    }
}
