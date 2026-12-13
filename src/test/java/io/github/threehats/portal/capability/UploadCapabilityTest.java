package io.github.threehats.portal.capability;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.capability.generated.GeneratedCapabilities;
import io.github.threehats.portal.interaction.AttachmentInput;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryRelayClient;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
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

/** {@code post_upload} sends the file of its file field through the upload helper, as the linked user. */
class UploadCapabilityTest {

    private static final String ID = "post_upload";
    private static final String USER = "aBcDeFgH12345678";
    private static final CapabilityRegistry REGISTRY = CapabilityRegistry.of(OverlayLoader.fromClasspath());

    private static GuildConfig guild() {
        GuildConfig guild = new GuildConfig();
        guild.guildId = "1";
        guild.relayUrl = "http://relay.test";
        return guild;
    }

    private static GrantedScopes allScopes() {
        return GrantedScopes.of(GeneratedCapabilities.all().stream()
            .filter(Capability::hasScope).map(Capability::scope).toList());
    }

    @Test
    void theFileGoesThroughTheHelperAndNotAsJson() throws Exception {
        FoundryRelayClient relay = mock(FoundryRelayClient.class);
        AttachmentInput attachments = mock(AttachmentInput.class);
        when(attachments.uploadToWorldFolder(any(), any(), anyString()))
            .thenReturn(new ObjectMapper().readTree("{\"success\":true,\"path\":\"discord-uploads/w/map-x.png\"}"));
        AttachmentInput.Attachment file = new AttachmentInput.Attachment(
            "https://cdn.discordapp.com/attachments/1/2/map.png", "map.png", "image/png", 10);
        GuildConfig guild = guild();

        CapabilityResult result = new CapabilityExecutor(relay, attachments).execute(CapabilityRequest.of(
            REGISTRY.find(ID), guild, CallerLink.code(USER, 4), allScopes(), Map.of("fileData", file.toJson())));

        verify(attachments).uploadToWorldFolder(eq(guild), eq(file), eq(USER));
        verify(relay, never()).post(any(), anyString(), anyMap(), anyMap());
        assertEquals("discord-uploads/w/map-x.png", result.json().path("path").asText());
    }

    @Test
    void theFormAlwaysAsksForTheFile() {
        ParamPlan plan = REGISTRY.find(ID).plan();
        assertEquals(1, plan.fields().size(), plan.fields().toString());
        ParamPlan.FormField field = plan.fields().get(0);
        assertEquals("fileData", field.name());
        assertEquals(FieldKind.ATTACHMENT, field.kind());
        assertTrue(field.required());
        assertTrue(REGISTRY.problems().stream().noneMatch(p -> p.contains(ID)), REGISTRY.problems().toString());
    }

    @Test
    void noFileStopsTheCall() {
        AttachmentInput attachments = mock(AttachmentInput.class);
        CapabilityException refused = assertThrows(CapabilityException.class, () ->
            new CapabilityExecutor(mock(FoundryRelayClient.class), attachments).execute(CapabilityRequest.of(
                REGISTRY.find(ID), guild(), CallerLink.code(USER, 4), allScopes(), Map.of())));
        assertEquals(CapabilityException.Kind.MISSING_VALUE, refused.getKind());
        verify(attachments, never()).uploadToWorldFolder(any(), any(), any());
    }
}
