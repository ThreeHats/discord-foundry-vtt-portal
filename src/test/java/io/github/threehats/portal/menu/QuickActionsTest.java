package io.github.threehats.portal.menu;

import io.github.threehats.portal.capability.CapabilityEntry;
import io.github.threehats.portal.capability.CapabilityRegistry;
import io.github.threehats.portal.capability.OverlayLoader;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Proves the overlay fields behind a landing screen button.
 *
 * <p>The test reads a fixture, not the real overlay, so that a change to the overlay does not
 * move the result. The fixture also shows the exact shape that an overlay entry must hold.
 */
class QuickActionsTest {

    private static final String FIXTURE = """
        {
          "capabilities": {
            "post_tables_tableId_roll": {
              "hub": "roll", "group": "Tables", "label": "Roll on a table",
              "quick": true, "order": 20
            },
            "post_roll": {
              "hub": "roll", "group": "Dice", "label": "Roll dice",
              "quick": true, "order": 10
            },
            "get_lastroll": {
              "hub": "roll", "group": "Dice", "label": "Show the last roll",
              "quick": true
            },
            "get_rolls": {
              "hub": "roll", "group": "Dice", "label": "Show the recent rolls"
            },
            "post_chat": {
              "hub": "chat", "group": "Messages", "label": "Send a message",
              "quick": false
            }
          }
        }
        """;

    @Test
    @DisplayName("only an entry that says quick gets a button")
    void readsTheQuickMark() {
        Map<String, Integer> found = QuickActions.parse(FIXTURE);
        assertEquals(List.of("post_tables_tableId_roll", "post_roll", "get_lastroll"),
            List.copyOf(found.keySet()), "the map keeps the document order");
        assertFalse(found.containsKey("get_rolls"), "an entry with no quick field gets no button");
        assertFalse(found.containsKey("post_chat"), "\"quick\": false gets no button");
    }

    @Test
    @DisplayName("order sorts the buttons, and an entry with no order goes last")
    void readsTheOrder() {
        Map<String, Integer> found = QuickActions.parse(FIXTURE);
        assertEquals(10, found.get("post_roll"));
        assertEquals(20, found.get("post_tables_tableId_roll"));
        assertEquals(QuickActions.LAST, found.get("get_lastroll"));
    }

    @Test
    @DisplayName("a document with no capabilities wrapper still reads")
    void readsAFlatDocument() {
        Map<String, Integer> found = QuickActions.parse(
            "{ \"post_roll\": { \"hub\": \"roll\", \"quick\": true, \"order\": 3 } }");
        assertEquals(Map.of("post_roll", 3), found);
    }

    @Test
    @DisplayName("a broken document takes no hub down")
    void survivesABrokenDocument() {
        assertEquals(Map.of(), QuickActions.parse("{ not json"));
        assertEquals(Map.of(), QuickActions.parse(""));
        assertEquals(Map.of(), QuickActions.parse(null));
    }

    @Test
    @DisplayName("the real overlay loads, and every marked id is readable")
    void readsTheRealOverlay() {
        QuickActions.reset();
        Map<String, Integer> found = QuickActions.all();
        for (Map.Entry<String, Integer> entry : found.entrySet()) {
            assertTrue(QuickActions.isQuick(entry.getKey()));
            assertEquals(entry.getValue(), QuickActions.order(entry.getKey()));
        }
        assertFalse(QuickActions.isQuick("no_such_capability"));
        assertEquals(QuickActions.LAST, QuickActions.order("no_such_capability"));
    }

    @Test
    @DisplayName("every quick mark names a capability that the registry surfaces")
    void quickMarksMatchTheRegistry() {
        // Two readers parse overlay.json. The registry reads the entries, and QuickActions
        // reads the quick and order fields. Neither one sees the other, thus a mark on an id
        // that the registry does not hold draws no button and says nothing. This test is
        // that missing word.
        QuickActions.reset();
        CapabilityRegistry registry = CapabilityRegistry.of(OverlayLoader.fromClasspath());
        for (String id : QuickActions.all().keySet()) {
            assertNotNull(registry.find(id),
                "overlay.json marks " + id + " as quick, and the registry holds no such entry. "
                    + "The landing screen of its hub draws no button for it.");
        }
    }

    @Test
    @DisplayName("no hub marks more quick actions than its landing screen can draw")
    void quickMarksFitTheLandingScreen() {
        // A landing screen holds two rows of five quick buttons. A mark above that count is
        // dropped when the screen is drawn, and the reader has no way to know.
        QuickActions.reset();
        CapabilityRegistry registry = CapabilityRegistry.of(OverlayLoader.fromClasspath());
        Map<MenuHub, Integer> counts = new EnumMap<>(MenuHub.class);
        for (String id : QuickActions.all().keySet()) {
            CapabilityEntry entry = registry.find(id);
            if (entry != null) {
                counts.merge(entry.overlay().hub(), 1, Integer::sum);
            }
        }
        int max = Navigator.MAX_QUICK_ROWS * Navigator.QUICK_PER_ROW;
        counts.forEach((hub, count) -> assertTrue(count <= max,
            hub + " holds " + max + " quick buttons, and overlay.json marks " + count + "."));
    }

    @Test
    @DisplayName("the button id of every quick mark fits in a Discord component id")
    void quickMarksFitAComponentId() {
        QuickActions.reset();
        String token = MenuStateCache.PREFIX + "x".repeat(MenuStateCache.TOKEN_LENGTH - MenuStateCache.PREFIX.length());
        assertFalse(QuickActions.all().isEmpty());
        for (String id : QuickActions.all().keySet()) {
            assertTrue(MenuIds.fitsWithTail(MenuIds.QUICK, token, id),
                "overlay.json marks " + id + " as quick, and its button id is above "
                    + MenuIds.MAX_LENGTH + " characters. The landing screen draws no button for it.");
            assertTrue(MenuIds.withTail(MenuIds.QUICK, token, id).length() <= MenuIds.MAX_LENGTH);
        }
        assertFalse(MenuIds.fitsWithTail(MenuIds.QUICK, token, "x".repeat(79)));
        assertTrue(MenuIds.fitsWithTail(MenuIds.QUICK, token, "x".repeat(78)));
        assertEquals(MenuIds.MAX_LENGTH, MenuIds.withTail(MenuIds.QUICK, token, "x".repeat(78)).length());
        assertThrows(IllegalArgumentException.class,
            () -> MenuIds.withTail(MenuIds.QUICK, token, "x".repeat(79)));
    }
}
