package io.github.threehats.portal.capability;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.capability.generated.GeneratedCapabilities;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryRelayClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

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
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Proves the body of a roll request and the Status button of its answer. */
class RollRequestBodyTest {

    private static final String ID = "post_rolls_request";
    private static final String USER = "aBcDeFgH12345678";
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final CapabilityRegistry REGISTRY = CapabilityRegistry.of(OverlayLoader.fromClasspath());

    @Test
    @DisplayName("the picks, the formula, the label and the visibility reach the relay body")
    @SuppressWarnings("unchecked")
    void buildsTheRequestBody() {
        FoundryRelayClient relay = mock(FoundryRelayClient.class);
        when(relay.post(any(), anyString(), anyMap(), anyMap()))
            .thenReturn(json("{\"data\":{\"id\":\"rollreq_1\",\"failed\":[]}}"));
        GuildConfig guild = new GuildConfig();
        guild.guildId = "1";
        guild.relayUrl = "http://relay.test";
        GrantedScopes scopes = GrantedScopes.of(GeneratedCapabilities.all().stream()
            .filter(Capability::hasScope).map(Capability::scope).toList());

        CapabilityResult result = new CapabilityExecutor(relay).execute(CapabilityRequest.of(REGISTRY.find(ID), guild,
            CallerLink.code(USER, 4), scopes, Map.of(
                "characters", "[\"Actor.vex\",\"Actor.orin\"]",
                "formula", ParamPlan.OTHER_CHOICE,
                "formula.other", "1d20 + @abilities.dex.mod + 2",
                "label", "Sneak past the guard",
                "visibility", "gm-only")));

        ArgumentCaptor<Map<String, Object>> body = ArgumentCaptor.forClass(Map.class);
        verify(relay).post(any(), eq("/rolls/request"), body.capture(), anyMap());
        JsonNode characters = assertInstanceOf(JsonNode.class, body.getValue().get("characters"));
        assertEquals(json("[\"Actor.vex\",\"Actor.orin\"]"), characters);
        assertEquals("1d20 + @abilities.dex.mod + 2", body.getValue().get("formula"));
        assertEquals("Sneak past the guard", body.getValue().get("label"));
        assertEquals("gm-only", body.getValue().get("visibility"));
        assertFalse(body.getValue().containsKey("timeoutSeconds"));
        assertFalse(body.getValue().containsKey("formula.other"));
        assertEquals("rollreq_1", result.json().path("id").asText());
    }

    @Test
    @DisplayName("the answer window reaches the relay body as a number of seconds, and No limit sends 0")
    @SuppressWarnings("unchecked")
    void sendsTheAnswerWindow() {
        FoundryRelayClient relay = mock(FoundryRelayClient.class);
        when(relay.post(any(), anyString(), anyMap(), anyMap()))
            .thenReturn(json("{\"data\":{\"id\":\"rollreq_1\",\"failed\":[]}}"));
        GuildConfig guild = new GuildConfig();
        guild.guildId = "1";
        guild.relayUrl = "http://relay.test";
        GrantedScopes scopes = GrantedScopes.of(GeneratedCapabilities.all().stream()
            .filter(Capability::hasScope).map(Capability::scope).toList());
        CapabilityExecutor executor = new CapabilityExecutor(relay);

        for (String window : new String[] {"3600", "0"}) {
            executor.execute(CapabilityRequest.of(REGISTRY.find(ID), guild, CallerLink.code(USER, 4), scopes,
                Map.of("characters", "[\"Actor.vex\"]", "formula", "1d20", "timeoutSeconds", window)));
        }

        ArgumentCaptor<Map<String, Object>> body = ArgumentCaptor.forClass(Map.class);
        verify(relay, times(2)).post(any(), eq("/rolls/request"), body.capture(), anyMap());
        assertEquals(3600L, body.getAllValues().get(0).get("timeoutSeconds"));
        assertEquals(0L, body.getAllValues().get(1).get("timeoutSeconds"));
    }

    @Test
    @DisplayName("the answer gives a Status button that reads the request")
    void followUpReadsTheStatus() {
        CapabilityOverlay.FollowUp followUp = REGISTRY.find(ID).overlay().followUp();

        assertEquals("get_rolls_request_rollRequestId", followUp.capability());
        assertEquals("rollRequestId", followUp.param());
        assertEquals("Status", followUp.label());
        assertEquals("rollreq_1735689600000_0a1b2c3d",
            followUp.valueIn(json("{\"id\":\"rollreq_1735689600000_0a1b2c3d\",\"failed\":[]}")));
        assertTrue(REGISTRY.problems().stream().noneMatch(p -> p.contains(ID)), REGISTRY.problems().toString());
        assertEquals(RenderKind.ROLL_REQUEST, REGISTRY.find(followUp.capability()).overlay().render());
    }

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
