package io.github.threehats.portal.capability;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.menu.MenuHub;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryRelayClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** A suggest source shows a list, and the executor sends the text that the user types. */
class SuggestSourceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private FoundryRelayClient relay;
    private CapabilityExecutor executor;
    private GuildConfig guild;

    @BeforeEach
    void setUp() throws Exception {
        relay = mock(FoundryRelayClient.class);
        executor = new CapabilityExecutor(relay);
        guild = new GuildConfig();
        guild.guildId = "1";
        guild.relayUrl = "http://relay.test";
        when(relay.post(any(), anyString(), anyMap(), anyMap())).thenReturn(MAPPER.readTree("{\"data\":{}}"));
    }

    private static Capability capability(ParamType type, boolean required) {
        return new Capability("t_suggest", "POST", "/t", "Test", "",
                List.of(new ParamSpec("formula", type, required, In.BODY, "The dice formula"),
                        new ParamSpec("label", ParamType.STRING, false, In.BODY, "")),
                false, null);
    }

    private static CapabilityOverlay overlay() {
        return new CapabilityOverlay("t_suggest", MenuHub.PARTY, "Rolls", "Ask for a roll",
                AccessLevel.GM, null, RenderKind.STATUS, Map.of(
                        "formula", new ParamOverlay("formula", ParamSource.SUGGEST, "Formula",
                                "{system}.rollFormulas", null, null, false, false),
                        "label", ParamOverlay.text("label")));
    }

    private Map<String, Object> send(boolean required, Map<String, String> values) {
        executor.execute(new CapabilityRequest(capability(ParamType.STRING, required), overlay(), guild,
                CallerLink.code("f1", 4), GrantedScopes.of("roll:execute"), values));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> body = ArgumentCaptor.forClass(Map.class);
        verify(relay).post(any(), anyString(), body.capture(), anyMap());
        return body.getValue();
    }

    @Test
    @DisplayName("a suggest source gives a select and a text input in one group")
    void planGivesTwoFields() {
        ParamPlan plan = ParamPlan.of(capability(ParamType.STRING, true), overlay());

        assertFalse(plan.hasGaps());
        assertEquals(List.of("formula", "formula.other", "label"),
                plan.fields().stream().map(ParamPlan.FormField::name).toList());
        ParamPlan.FormField select = plan.field("formula");
        assertEquals(FieldKind.SUGGEST, select.kind());
        assertEquals("{system}.rollFormulas", select.choices());
        assertFalse(select.required(), "the user may type a value and choose no suggestion");
        assertEquals("formula", select.object());
        assertTrue(select.objectRequired());
        ParamPlan.FormField other = plan.field("formula.other");
        assertEquals(FieldKind.TEXT, other.kind());
        assertEquals("Other formula", other.label());
        assertEquals("formula", other.object());
    }

    @Test
    @DisplayName("a suggest source on a JSON array is a gap")
    void arrayIsAGap() {
        ParamPlan plan = ParamPlan.of(capability(ParamType.ARRAY, true), overlay());

        assertTrue(plan.hasGaps());
        assertEquals("formula", plan.unsupported().get(0).name());
        assertNull(plan.field("formula"));
    }

    @Test
    @DisplayName("the loader reads a suggest source and refuses one with no list")
    void loaderReadsSuggest() {
        OverlayDocument document = OverlayLoader.parse("""
                {"t": {"hub": "party", "group": "Rolls", "label": "Ask", "params": {
                  "formula": {"from": "suggest", "choices": "{system}.rollFormulas"}}}}
                """, null);
        ParamOverlay formula = document.entries().get("t").param("formula");
        assertEquals(ParamSource.SUGGEST, formula.from());
        assertEquals("{system}.rollFormulas", formula.choices());

        assertThrows(IllegalStateException.class, () -> OverlayLoader.parse("""
                {"t": {"hub": "party", "group": "Rolls", "label": "Ask", "params": {
                  "formula": {"from": "suggest"}}}}
                """, null));
    }

    @Test
    @DisplayName("the executor sends the chosen suggestion")
    void sendsTheSuggestion() {
        Map<String, Object> body = send(true, Map.of("formula", "1d20 + @abilities.dex.mod",
                "formula.other", "2d6"));

        assertEquals("1d20 + @abilities.dex.mod", body.get("formula"));
        assertFalse(body.containsKey("formula.other"));
    }

    @Test
    @DisplayName("the executor sends the typed text after Other")
    void sendsTheTypedTextAfterOther() {
        assertEquals("3d6 + 2", send(true, Map.of("formula", ParamPlan.OTHER_CHOICE,
                "formula.other", " 3d6 + 2 ")).get("formula"));
    }

    @Test
    @DisplayName("the executor sends the typed text when the user chose no suggestion")
    void sendsTheTypedTextWithNoChoice() {
        assertEquals("any text at all", send(true, Map.of("formula.other", "any text at all")).get("formula"),
                "the suggestions do not limit the value");
    }

    @Test
    @DisplayName("a required suggest value with no choice and no text stops the call")
    void missingValueStops() {
        CapabilityException e = assertThrows(CapabilityException.class,
                () -> executor.execute(new CapabilityRequest(capability(ParamType.STRING, true), overlay(), guild,
                        CallerLink.code("f1", 4), GrantedScopes.of("roll:execute"),
                        Map.of("formula", ParamPlan.OTHER_CHOICE, "formula.other", " "))));

        assertEquals(CapabilityException.Kind.MISSING_VALUE, e.getKind());
        assertTrue(e.getMessage().contains("**Formula**"), e.getMessage());
        verifyNoInteractions(relay);
    }
}
