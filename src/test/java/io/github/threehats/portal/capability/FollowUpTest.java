package io.github.threehats.portal.capability;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.menu.MenuHub;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Proves that an overlay entry can name a second capability that its answer runs. */
class FollowUpTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final String TARGET = "get_rolls_request_rollRequestId";

    @Test
    @DisplayName("the loader reads a follow-up, and the parameter defaults to the last key of the path")
    void loaderReadsFollowUp() {
        OverlayDocument document = OverlayLoader.parse("""
                {"t": {"hub": "party", "group": "Rolls", "label": "Ask",
                  "followUp": {"capability": "get_x", "path": "request.rollRequestId", "label": "Status"}}}
                """, null);
        CapabilityOverlay.FollowUp followUp = document.entries().get("t").followUp();

        assertEquals(new CapabilityOverlay.FollowUp("get_x", "request.rollRequestId", "rollRequestId", "Status"),
                followUp);
        assertNull(OverlayLoader.parse("""
                {"t": {"hub": "party", "group": "Rolls", "label": "Ask"}}
                """, null).entries().get("t").followUp());
        assertThrows(IllegalStateException.class, () -> OverlayLoader.parse("""
                {"t": {"hub": "party", "group": "Rolls", "label": "Ask", "followUp": {"path": "id"}}}
                """, null));
    }

    @Test
    @DisplayName("the value comes from the path, and only a text or a number counts")
    void readsTheValue() throws Exception {
        CapabilityOverlay.FollowUp nested = new CapabilityOverlay.FollowUp(TARGET, "request.id", "rollRequestId", null);
        CapabilityOverlay.FollowUp top = new CapabilityOverlay.FollowUp(TARGET, "id", "rollRequestId", null);

        assertEquals("rr_1", nested.valueIn(MAPPER.readTree("{\"request\":{\"id\":\"rr_1\"}}")));
        assertEquals("42", top.valueIn(MAPPER.readTree("{\"id\":42}")));
        assertNull(top.valueIn(MAPPER.readTree("{\"id\":{\"a\":1}}")));
        assertNull(top.valueIn(MAPPER.readTree("{\"id\":\"  \"}")));
        assertNull(nested.valueIn(MAPPER.readTree("{\"request\":\"rr_1\"}")));
        assertNull(top.valueIn(MAPPER.readTree("[]")));
    }

    @Test
    @DisplayName("the registry names a follow-up to a capability it does not surface, or to an unknown parameter")
    void registryNamesABadFollowUp() {
        CapabilityOverlay target = new CapabilityOverlay(TARGET, MenuHub.PARTY, "Rolls", "Read a roll request",
                AccessLevel.GM, null, RenderKind.RAW, Map.of("rollRequestId", ParamOverlay.text("rollRequestId")));
        CapabilityOverlay good = withFollowUp(new CapabilityOverlay.FollowUp(TARGET, "id", "rollRequestId", null));
        CapabilityOverlay badParam = withFollowUp(new CapabilityOverlay.FollowUp(TARGET, "id", null, null));
        CapabilityOverlay missing = withFollowUp(new CapabilityOverlay.FollowUp("get_rolls", "id", null, null));

        assertEquals(List.of(), problems(Map.of("post_roll", good, TARGET, target)));
        List<String> param = problems(Map.of("post_roll", badParam, TARGET, target));
        assertEquals(1, param.size());
        assertTrue(param.get(0).contains("\"id\""), param.get(0));
        List<String> absent = problems(Map.of("post_roll", missing));
        assertEquals(1, absent.size());
        assertTrue(absent.get(0).contains("get_rolls"), absent.get(0));
    }

    private static CapabilityOverlay withFollowUp(CapabilityOverlay.FollowUp followUp) {
        return new CapabilityOverlay("post_roll", MenuHub.ROLL, "Dice", "Roll dice", AccessLevel.PLAYER, null,
                RenderKind.ROLL, Map.of("formula", ParamOverlay.text("formula")), followUp);
    }

    private static List<String> problems(Map<String, CapabilityOverlay> entries) {
        return CapabilityRegistry.of(new OverlayDocument(entries, Map.of())).problems().stream()
                .filter(p -> p.contains("follow-up"))
                .toList();
    }
}
