package io.github.threehats.portal.capability;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.capability.generated.GeneratedCapabilities;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryRelayClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Proves the body of a player prompt and the Show answers button of its answer. */
class PlayerPromptBodyTest {

    private static final String ID = "post_players_prompt";
    private static final String USER = "aBcDeFgH12345678";
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final CapabilityRegistry REGISTRY = CapabilityRegistry.of(OverlayLoader.fromClasspath());

    @SuppressWarnings("unchecked")
    private static Map<String, Object> send(Map<String, String> values) {
        FoundryRelayClient relay = mock(FoundryRelayClient.class);
        when(relay.post(any(), anyString(), anyMap(), anyMap()))
            .thenReturn(json("{\"data\":{\"id\":\"prompt_1\",\"failed\":[]}}"));
        GuildConfig guild = new GuildConfig();
        guild.guildId = "1";
        guild.relayUrl = "http://relay.test";
        GrantedScopes scopes = GrantedScopes.of(GeneratedCapabilities.all().stream()
            .filter(Capability::hasScope).map(Capability::scope).toList());

        CapabilityResult result = new CapabilityExecutor(relay).execute(CapabilityRequest.of(REGISTRY.find(ID), guild,
            CallerLink.code(USER, 4), scopes, values));

        ArgumentCaptor<Map<String, Object>> body = ArgumentCaptor.forClass(Map.class);
        verify(relay).post(any(), eq("/players/prompt"), body.capture(), anyMap());
        assertEquals("prompt_1", result.json().path("id").asText());
        return body.getValue();
    }

    @Test
    @DisplayName("the typed options build the options array in form order, and an empty field is left out")
    void optionsBuildTheArray() {
        Map<String, String> values = new HashMap<>(Map.of(
            "users", "[\"user-sam\",\"user-alex\"]",
            "question", "Which tunnel?",
            "options.1", " Left ",
            "options.3", "Right"));
        values.put("options.2", "  ");
        values.put("options", "[\"Injected\"]");

        Map<String, Object> body = send(values);

        assertEquals(json("[\"user-sam\",\"user-alex\"]"), assertInstanceOf(JsonNode.class, body.get("users")));
        assertEquals("Which tunnel?", body.get("question"));
        assertEquals(json("[\"Left\",\"Right\"]"), assertInstanceOf(JsonNode.class, body.get("options")));
        assertFalse(body.keySet().stream().anyMatch(k -> k.startsWith("options.")), body.toString());
    }

    @Test
    @DisplayName("the visibility and the answer window reach the relay body")
    void sendsTheVisibilityAndTheAnswerWindow() {
        Map<String, Object> body = send(Map.of(
            "users", "[\"user-sam\"]",
            "question", "Who keeps watch?",
            "visibility", "gm-only",
            "timeoutSeconds", "300"));

        assertEquals("gm-only", body.get("visibility"));
        assertEquals(300L, body.get("timeoutSeconds"));
    }

    @Test
    @DisplayName("no answer window and no visibility leave the relay defaults")
    void noChoiceLeavesTheDefaults() {
        Map<String, Object> body = send(Map.of(
            "users", "[\"user-sam\"]",
            "question", "What do you do?"));

        assertFalse(body.containsKey("visibility"), body.toString());
        assertFalse(body.containsKey("timeoutSeconds"), body.toString());
    }

    @Test
    @DisplayName("no option sends a free text prompt with no options")
    void noOptionsSendsFreeText() {
        Map<String, Object> body = send(Map.of(
            "users", "[\"user-sam\"]",
            "question", "What do you do?"));

        assertEquals("What do you do?", body.get("question"));
        assertFalse(body.containsKey("options"), body.toString());
    }

    @Test
    @DisplayName("the answer gives a Show answers button that reads the prompt")
    void followUpReadsTheAnswers() {
        CapabilityOverlay.FollowUp followUp = REGISTRY.find(ID).overlay().followUp();

        assertEquals("get_players_prompt_promptId", followUp.capability());
        assertEquals("promptId", followUp.param());
        assertEquals("Show answers", followUp.label());
        assertEquals("prompt_1735689600000_0a1b2c3d",
            followUp.valueIn(json("{\"id\":\"prompt_1735689600000_0a1b2c3d\",\"failed\":[]}")));
        assertTrue(REGISTRY.problems().stream().noneMatch(p -> p.contains(ID)), REGISTRY.problems().toString());
        assertEquals(RenderKind.PROMPT, REGISTRY.find(followUp.capability()).overlay().render());
    }

    @Test
    @DisplayName("a list needs a count, and a count needs a list")
    void listNeedsACount() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () ->
            new ParamOverlay("options", ParamSource.LIST, null, null, null, null, false, false, null, 0));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () ->
            new ParamOverlay("question", ParamSource.TEXT, null, null, null, null, false, false, null, 3));
    }

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
