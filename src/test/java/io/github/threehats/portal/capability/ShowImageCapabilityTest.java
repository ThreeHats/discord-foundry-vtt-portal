package io.github.threehats.portal.capability;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.capability.generated.GeneratedCapabilities;
import io.github.threehats.portal.interaction.AttachmentInput;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryRelayClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** "Show an image to the players" takes a path or a URL, or a file that the bot uploads first. */
class ShowImageCapabilityTest {

    private static final String ID = "post_players_show_image";
    private static final String USER = "aBcDeFgH12345678";
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final CapabilityRegistry REGISTRY = CapabilityRegistry.of(OverlayLoader.fromClasspath());
    private static final AttachmentInput.Attachment FILE = new AttachmentInput.Attachment(
        "https://cdn.discordapp.com/attachments/1/2/handout.png", "handout.png", "image/png", 10);

    private final FoundryRelayClient relay = mock(FoundryRelayClient.class);
    private final AttachmentInput attachments = mock(AttachmentInput.class);
    private final GuildConfig guild = guild();

    private static GuildConfig guild() {
        GuildConfig guild = new GuildConfig();
        guild.guildId = "1";
        guild.relayUrl = "http://relay.test";
        return guild;
    }

    private CapabilityResult run(Map<String, String> values) {
        GrantedScopes scopes = GrantedScopes.of(GeneratedCapabilities.all().stream()
            .filter(Capability::hasScope).map(Capability::scope).toList());
        return new CapabilityExecutor(relay, attachments).execute(CapabilityRequest.of(
            REGISTRY.find(ID), guild, CallerLink.code(USER, 4), scopes, values));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> sentBody() {
        ArgumentCaptor<Map<String, Object>> body = ArgumentCaptor.forClass(Map.class);
        verify(relay).post(any(), eq("/players/show-image"), body.capture(), anyMap());
        return body.getValue();
    }

    @Test
    @DisplayName("the form has a path or URL field and a file field, and the user must fill one")
    void formHasTheTwoFields() {
        ParamPlan plan = REGISTRY.find(ID).plan();
        assertEquals(List.of("src", "src.file"), plan.fields().subList(0, 2).stream()
            .map(ParamPlan.FormField::name).toList());
        ParamPlan.FormField text = plan.field("src");
        ParamPlan.FormField file = plan.field("src.file");
        assertEquals(FieldKind.TEXT, text.kind());
        assertEquals(FieldKind.ATTACHMENT, file.kind());
        assertEquals("Image file", file.label());
        for (ParamPlan.FormField field : List.of(text, file)) {
            assertFalse(field.required());
            assertEquals("src", field.object());
            assertTrue(field.objectRequired());
        }
        assertTrue(REGISTRY.problems().stream().noneMatch(p -> p.contains(ID)), REGISTRY.problems().toString());
    }

    @Test
    @DisplayName("a typed path goes to the relay as it is, with no upload")
    void typedPathGoesAsItIs() throws Exception {
        when(relay.post(any(), anyString(), anyMap(), anyMap())).thenReturn(MAPPER.readTree("{\"success\":true}"));

        run(Map.of("src", "worlds/w/handouts/map.webp", "title", "The old map"));

        assertEquals("worlds/w/handouts/map.webp", sentBody().get("src"));
        verify(attachments, never()).uploadToWorldFolder(any(), any(), any());
    }

    @Test
    @DisplayName("an attached file is uploaded as the linked user, and its path goes to the relay")
    void attachedFileIsUploadedFirst() throws Exception {
        when(attachments.uploadToWorldFolder(any(), any(), anyString()))
            .thenReturn(MAPPER.readTree("{\"success\":true,\"path\":\"discord-uploads/w/handout-x.png\"}"));
        when(relay.post(any(), anyString(), anyMap(), anyMap())).thenReturn(MAPPER.readTree("{\"success\":true}"));

        run(Map.of("src.file", FILE.toJson()));

        verify(attachments).uploadToWorldFolder(eq(guild), eq(FILE), eq(USER));
        Map<String, Object> body = sentBody();
        assertEquals("discord-uploads/w/handout-x.png", body.get("src"));
        assertFalse(body.containsKey("src.file"), body.toString());
    }

    @Test
    @DisplayName("a path and a file together stop the call before the upload")
    void bothStopTheCall() {
        CapabilityException refused = assertThrows(CapabilityException.class,
            () -> run(Map.of("src", "https://example.com/a.png", "src.file", FILE.toJson())));

        assertEquals(CapabilityException.Kind.BAD_VALUE, refused.getKind());
        verify(attachments, never()).uploadToWorldFolder(any(), any(), any());
        verify(relay, never()).post(any(), anyString(), anyMap(), anyMap());
    }

    @Test
    @DisplayName("an upload answer with no path stops the call")
    void uploadWithNoPathStopsTheCall() throws Exception {
        when(attachments.uploadToWorldFolder(any(), any(), anyString()))
            .thenReturn(MAPPER.readTree("{\"success\":true}"));

        CapabilityException refused = assertThrows(CapabilityException.class,
            () -> run(Map.of("src.file", FILE.toJson())));

        assertEquals(CapabilityException.Kind.RELAY_ERROR, refused.getKind());
        verify(relay, never()).post(any(), anyString(), anyMap(), anyMap());
    }
}
